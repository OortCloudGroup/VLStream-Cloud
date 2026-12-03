"""Copy only the node's verified YOLOv8m preset into a continuous detection run."""
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import sys
import tempfile


def regular_file(path):
    before = path.lstat()
    if not stat.S_ISREG(before.st_mode):
        raise ValueError('INVALID_PRESET_FILE')
    flags = os.O_RDONLY | getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_NONBLOCK', 0) | getattr(os, 'O_BINARY', 0)
    handle = os.fdopen(os.open(path, flags), 'rb')
    if not os.path.samestat(before, os.fstat(handle.fileno())):
        handle.close()
        raise ValueError('INVALID_PRESET_FILE')
    return handle


def stage(work_dir, run_dir, expected_digest, expected_size):
    if not re.fullmatch('[0-9a-f]{64}', expected_digest) or not 0 < expected_size <= 1024 ** 3:
        raise ValueError('INVALID_PRESET_IDENTITY')
    cache = Path(work_dir) / 'models'
    cache_identity = cache.lstat()
    if not stat.S_ISDIR(cache_identity.st_mode):
        raise ValueError('INVALID_PRESET_DIRECTORY')
    temporary = None
    try:
        with regular_file(cache / 'presets.json') as index:
            if os.fstat(index.fileno()).st_size > 65536:
                raise ValueError('INVALID_PRESET_MANIFEST')
            manifest = json.load(index)
        if (manifest.get('format') != 1 or manifest.get('ultralytics') != '8.3.240'
                or manifest.get('files', {}).get('yolov8m.pt') != expected_digest):
            raise ValueError('PRESET_MANIFEST_CHANGED')
        target = Path(run_dir) / 'models' / '0.pt'
        digest = hashlib.sha256()
        with regular_file(cache / 'yolov8m.pt') as source:
            if os.fstat(source.fileno()).st_size != expected_size:
                raise ValueError('PRESET_SIZE_CHANGED')
            with tempfile.NamedTemporaryFile(dir=target.parent, delete=False) as output:
                temporary = Path(output.name)
                remaining = expected_size
                while remaining:
                    block = source.read(min(1024 * 1024, remaining))
                    if not block:
                        raise ValueError('PRESET_SIZE_CHANGED')
                    output.write(block)
                    digest.update(block)
                    remaining -= len(block)
                if source.read(1) or digest.hexdigest() != expected_digest:
                    raise ValueError('PRESET_CONTENT_CHANGED')
        if not os.path.samestat(cache_identity, cache.lstat()):
            raise ValueError('PRESET_DIRECTORY_CHANGED')
        os.replace(temporary, target)
        temporary = None
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


if __name__ == '__main__':
    stage(sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4]))
