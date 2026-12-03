"""Directional passages for a single video binding and its per-run durable outbox."""

from contextlib import closing
from dataclasses import dataclass
import math
from pathlib import Path
import sqlite3


class DirectedLine:
    def __init__(self, rule, width, height):
        self.ax, self.ay = rule['ax'] * width, rule['ay'] * height
        self.dx = rule['bx'] * width - self.ax
        self.dy = rule['by'] * height - self.ay
        self.length = math.hypot(self.dx, self.dy)
        if self.length <= 0:
            raise ValueError('INVALID_COUNTING_LINE')
        self.margin = max(2.0, min(width, height) * .012)
        self.positive_in = rule['positiveIn']

    def distance(self, point):
        return (self.dx * (point[1] - self.ay) - self.dy * (point[0] - self.ax)) / self.length

    def crosses_segment(self, previous, current, fraction):
        x = previous[0] + fraction * (current[0] - previous[0]) - self.ax
        y = previous[1] + fraction * (current[1] - previous[1]) - self.ay
        return 0 <= x * self.dx + y * self.dy <= self.length * self.length


@dataclass
class Track:
    box: tuple
    at: int
    vx: float = 0.
    vy: float = 0.
    stable_side: int = 0
    candidate: int = 0
    confirmations: int = 0
    last_off_line: tuple = None
    on_line: tuple = None
    crossing: tuple = None

    def follow(self, box, at):
        elapsed = at - self.at
        if elapsed > 0:
            dx = (box[0] + box[2] - self.box[0] - self.box[2]) / 2
            dy = box[3] - self.box[3]
            self.vx = .25 * self.vx + .75 * dx / elapsed
            self.vy = .25 * self.vy + .75 * dy / elapsed
        self.box, self.at = box, at

    def passage(self, line):
        point = ((self.box[0] + self.box[2]) / 2, self.box[3])
        distance = line.distance(point)
        # Follow the actual observed polyline, so walking around an endpoint cannot count.
        if abs(distance) <= 1e-6:
            self.on_line = (point, self.at)
        else:
            if self.last_off_line:
                previous, previous_at, old_distance = self.last_off_line
                if old_distance * distance < 0:
                    if self.on_line:
                        previous, previous_at = self.on_line
                        fraction = 0.
                    else:
                        fraction = old_distance / (old_distance - distance)
                    side = 1 if distance > 0 else -1
                    crossed_at = round(previous_at + fraction * (self.at - previous_at))
                    self.crossing = (side, crossed_at) if line.crosses_segment(previous, point, fraction) else None
            self.last_off_line = (point, self.at, distance)
            self.on_line = None
        if abs(distance) < line.margin:
            self.candidate = self.confirmations = 0
            return None
        side = 1 if distance > 0 else -1
        if side != self.candidate:
            self.candidate, self.confirmations = side, 0
        self.confirmations += 1
        if self.confirmations < 2 or side == self.stable_side:
            return None
        previous_side, self.stable_side = self.stable_side, side
        crossing, self.crossing = self.crossing, None
        if previous_side and crossing and crossing[0] == side:
            direction = 'IN' if (side > 0) == line.positive_in else 'OUT'
            return {'detectedAt': crossing[1], 'direction': direction}
        return None


def match_tracks(tracks, boxes, at, image_size):
    """Globally assign detections using predicted feet positions, overlap and box scale."""
    import numpy as np
    from scipy.optimize import linear_sum_assignment

    old = np.asarray([track.box for track in tracks], dtype=float)
    new = np.asarray(boxes, dtype=float)
    displacement = np.asarray([((at - track.at) * track.vx, (at - track.at) * track.vy) for track in tracks])
    prediction = old + np.tile(displacement, (1, 2))
    old_wh = old[:, 2:] - old[:, :2]
    new_wh = new[:, 2:] - new[:, :2]
    sizes = (old_wh[:, None, :] + new_wh) / 2
    dx = ((prediction[:, 0] + prediction[:, 2])[:, None] - (new[:, 0] + new[:, 2])) / 2
    dy = prediction[:, 3, None] - new[:, 3]
    floor = min(image_size) * .025
    distance = np.hypot(dx / np.maximum(sizes[:, :, 0], floor),
                        dy / np.maximum(sizes[:, :, 1] * .65, floor))
    overlap = np.maximum(0, np.minimum(prediction[:, None, 2:], new[:, 2:])
                         - np.maximum(prediction[:, None, :2], new[:, :2])).prod(axis=2)
    union = old_wh.prod(axis=1)[:, None] + new_wh.prod(axis=1) - overlap
    scale = np.maximum(old_wh[:, None] / new_wh, new_wh / old_wh[:, None]).max(axis=2)
    cost = distance + .35 * (1 - overlap / union)
    valid = (distance <= 1.15) & (scale <= 2.5)
    # Ineligible assignments have a larger cost than any complete set of eligible pairs.
    rows, cols = linear_sum_assignment(np.where(valid, cost, 10000.))
    return [(i, j) for i, j in zip(rows, cols) if valid[i, j]]


class LineCounter:
    max_gap_ms = 700

    def __init__(self, rule):
        self.rule = rule
        self.context = None
        self.last_frame = None
        self.tracks = []

    def observe(self, detections, at, width, height, stream_generation):
        context = (width, height, stream_generation)
        if self.context != context:
            self.line = DirectedLine(self.rule, width, height)
            self.tracks.clear()
            self.last_frame = None
            self.context = context
        if self.last_frame is not None and at <= self.last_frame:
            return []
        self.last_frame = at
        boxes = []
        for detection in detections:
            box = detection['box']
            if (detection['classId'] == self.rule['classId'] and len(box) == 4 and
                    all(math.isfinite(v) for v in box) and box[2] > box[0] and box[3] > box[1]):
                boxes.append(tuple(box))
        self.tracks = [track for track in self.tracks if at - track.at <= self.max_gap_ms]
        matched = match_tracks(self.tracks, boxes, at, (width, height)) if boxes and self.tracks else []
        observed, used_boxes = [], set()
        for i, j in matched:
            track = self.tracks[i]
            track.follow(boxes[j], at)
            observed.append(track)
            used_boxes.add(j)
        for j, box in enumerate(boxes):
            if j not in used_boxes:
                track = Track(box, at)
                self.tracks.append(track)
                observed.append(track)
        return [event for track in observed if (event := track.passage(self.line)) is not None]


class PassageOutbox:
    filename = 'passages.sqlite3'
    batch_size = 128
    backlog_limit = 16384

    def __init__(self, root):
        self.db = sqlite3.connect(Path(root) / self.filename)
        self.db.execute('PRAGMA journal_mode=WAL')
        self.db.execute('CREATE TABLE IF NOT EXISTS passage(seq INTEGER PRIMARY KEY AUTOINCREMENT, '
                        'binding TEXT NOT NULL, class_id INTEGER NOT NULL, observed_at INTEGER NOT NULL, direction TEXT)')
        self.last_minute = {}

    def observe(self, binding, class_id, at, crossings):
        minute = at // 60000
        coverage = self.last_minute.get(binding) != minute
        if not crossings and not coverage:
            return
        records = [(binding, class_id, event['detectedAt'], event['direction']) for event in crossings]
        if coverage:
            records.append((binding, class_id, at, None))
        with self.db:
            self.db.executemany('INSERT INTO passage(binding,class_id,observed_at,direction) VALUES(?,?,?,?)', records)
            backlog = self.db.execute('SELECT COUNT(*) FROM passage').fetchone()[0]
        self.last_minute[binding] = minute
        # The last observed frame is durable before stopping under prolonged backend outages.
        if backlog >= self.backlog_limit:
            raise RuntimeError('PASSAGE_BACKLOG_LIMIT')

    def close(self):
        self.db.close()

    @classmethod
    def read(cls, root):
        result = {'passages': [], 'passageCoverage': []}
        path = Path(root) / cls.filename
        if not path.is_file():
            return result
        with closing(sqlite3.connect(path)) as db:
            # A status poll can arrive between file creation and the initial schema transaction.
            if not db.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='passage'").fetchone():
                return result
            rows = db.execute('SELECT seq,binding,class_id,observed_at,direction FROM passage ORDER BY seq LIMIT ?',
                              (cls.batch_size,))
            for seq, binding, class_id, at, direction in rows:
                record = dict(seq=seq, bindingId=binding, classId=class_id, detectedAt=at)
                if direction is None:
                    result['passageCoverage'].append(record)
                else:
                    result['passages'].append(dict(record, direction=direction))
        return result

    @classmethod
    def acknowledge(cls, root, seq):
        path = Path(root) / cls.filename
        if type(seq) != int or seq <= 0 or not path.is_file():
            raise ValueError('INVALID_PASSAGE_ACK')
        with closing(sqlite3.connect(path)) as db, db:
            db.execute('BEGIN IMMEDIATE')
            maximum = db.execute("SELECT seq FROM sqlite_sequence WHERE name='passage'").fetchone()
            pending = db.execute('SELECT COUNT(*) FROM passage WHERE seq<=?', (seq,)).fetchone()[0]
            if not maximum or seq > maximum[0] or pending > cls.batch_size:
                raise ValueError('INVALID_PASSAGE_ACK')
            db.execute('DELETE FROM passage WHERE seq<=?', (seq,))
