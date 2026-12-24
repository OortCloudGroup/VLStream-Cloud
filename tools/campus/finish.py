"""Package a completed, trusted VLS SVP worker job locally. No upload or camera access."""
import argparse
import json
from pathlib import Path
import shutil
import tempfile
import uuid

from prepare import sha


def regular(path, limit):
    if path.is_symlink() or not path.is_file() or not 0 < path.stat().st_size <= limit:
        raise ValueError(f'Missing, linked or invalid file: {path.name}')
    return path


def finish(folder, output):
    if folder.is_symlink() or str(uuid.UUID(folder.name)) != folder.name:
        raise ValueError('Select a conversion UUID directory')
    if output.exists() or output.is_symlink():
        raise FileExistsError(output)
    request, result = [json.loads(regular(folder / name, 65536).read_text(encoding='utf-8'))
                       for name in ('request.json', 'result.json')]
    if request.get('protocol') != 1 or result.get('state') != 'COMPLETED' or any(
            record.get('id') != folder.name or record.get('soc') != 'Hi3519DV500' for record in (request, result)):
        raise ValueError('Missing or inconsistent Hi3519DV500 conversion receipt')
    for name, limit in [('model.pt', 500 << 20), ('classes.yaml', 1 << 20)]:
        if sha(regular(folder / name, limit)) != request['sha256'][name]:
            raise ValueError('Conversion input mismatch')
    model = regular(folder / 'model_original.om', 100 << 20)
    if model.stat().st_size < 1024 or result.get('size') != model.stat().st_size:
        raise ValueError('Invalid OM size')
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        stage = Path(tmp) / 'bundle'
        stage.mkdir()
        manifest = dict(schema_version=1, model_format='om', target_chip='Hi3519DV500',
                        runtime='svp-acl', algorithm_type='detection')
        for key, source, name, expected in [('model', model, 'model.om', result['sha256']),
                                            ('classes', folder / 'classes.yaml', 'classes.yaml', request['sha256']['classes.yaml'])]:
            target = stage / name
            shutil.copyfile(source, target)
            if sha(target) != expected:
                raise ValueError(f'Checksum mismatch for {name}')
            manifest[key] = dict(path=name, size=target.stat().st_size, sha256=expected)
        (stage / 'vls-device-manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
        stage.rename(output)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('job', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    finish(args.job, args.output)
