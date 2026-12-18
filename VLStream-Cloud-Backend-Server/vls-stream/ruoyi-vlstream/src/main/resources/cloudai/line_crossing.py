"""Line crossings and polygon visits for one video binding and its per-run durable outbox."""

from contextlib import closing
from dataclasses import dataclass, field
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


class Zone:
    def __init__(self, rule):
        self.id = rule['id']
        self.name = rule['name']
        self.alerts = rule['alerts']
        self.inertia = rule['inertia']
        self.dwell_ms = rule['loiteringTime'] * 1000
        vertices = [(point['x'], point['y']) for point in rule['points']]
        self.edges = list(zip(vertices, vertices[1:] + vertices[:1]))
        xs, ys = zip(*vertices)
        self.bounds = min(xs), min(ys), max(xs), max(ys)

    def contains(self, x, y):
        left, top, right, bottom = self.bounds
        if not (left <= x <= right and top <= y <= bottom):
            return False
        # Cast a horizontal ray. Half-open edges count a shared vertex only once.
        inside = False
        for (ax, ay), (bx, by) in self.edges:
            cross = (bx - ax) * (y - ay) - (by - ay) * (x - ax)
            if abs(cross) <= 1e-12 and min(ax, bx) <= x <= max(ax, bx) and min(ay, by) <= y <= max(ay, by):
                return True
            if (ay > y) != (by > y) and (cross > 0) == (by > ay):
                inside = not inside
        return inside


@dataclass
class ZoneVisit:
    inside: bool = False
    consecutive: int = 0
    since: int = 0

    def observe(self, zone, inside, at):
        if self.inside == inside:
            self.consecutive = 0
            return None
        if not self.consecutive:
            self.since = at
        self.consecutive += 1
        if self.consecutive < zone.inertia or (inside and at - self.since < zone.dwell_ms):
            return None
        self.inside = inside
        self.consecutive = 0
        return 'IN' if inside else 'OUT'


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
    visits: dict = field(default_factory=dict)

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
        self.line_class = rule['classId'] if 'ax' in rule else None
        self.zones = {}
        for zone in rule.get('zones', []):
            self.zones.setdefault(zone['classId'], []).append(Zone(zone))
        self.tracks = {}
        self.zone_alerts = {}

    def observe(self, detections, at, width, height, stream_generation):
        self.zone_alerts.clear()
        context = (width, height, stream_generation)
        if self.context != context:
            if self.line_class is not None:
                self.line = DirectedLine(self.rule, width, height)
            self.tracks.clear()
            self.last_frame = None
            self.context = context
        if self.last_frame is not None and at <= self.last_frame:
            return []
        by_class = {}
        for detection in detections:
            category = detection['classId']
            box = detection['box']
            if ((category == self.line_class or category in self.zones) and len(box) == 4 and
                    all(math.isfinite(v) for v in box) and box[2] > box[0] and box[3] > box[1]):
                by_class.setdefault(category, []).append(detection)
        passages = []
        for category, objects in by_class.items():
            # One association per class, shared by all its zones and the optional line.
            for track, detection in self._follow(category, objects, at, (width, height)):
                if category == self.line_class:
                    crossing = track.passage(self.line)
                    if crossing:
                        passages.append(crossing)
                x, y = (track.box[0] + track.box[2]) / (2 * width), track.box[3] / height
                for zone in self.zones.get(category, ()):
                    visit = track.visits.setdefault(zone.id, ZoneVisit())
                    direction = visit.observe(zone, zone.contains(x, y), at)
                    if direction:
                        passages.append(dict(zoneId=zone.id, direction=direction, detectedAt=at))
                        if direction == 'IN' and zone.alerts:
                            self.zone_alerts.setdefault(zone.id, []).append(dict(detection, zoneId=zone.id, zoneName=zone.name))
        self.last_frame = at
        return passages

    def _follow(self, category, objects, at, image_size):
        tracks = [track for track in self.tracks.get(category, ()) if at - track.at <= self.max_gap_ms]
        self.tracks[category] = tracks
        boxes = [tuple(item['box']) for item in objects]
        matches = {j: tracks[i] for i, j in match_tracks(tracks, boxes, at, image_size)} if tracks else {}
        for index, box in enumerate(boxes):
            track = matches.get(index)
            if track is None:
                track = Track(box, at)
                tracks.append(track)
            else:
                if track.at != self.last_frame:
                    # A miss breaks a pending confirmation but cannot create an exit.
                    for visit in track.visits.values():
                        visit.consecutive = 0
                track.follow(box, at)
            yield track, objects[index]


class PassageOutbox:
    filename = 'passages.sqlite3'
    batch_size = 128
    backlog_limit = 16384

    def __init__(self, root):
        self.db = sqlite3.connect(Path(root) / self.filename)
        self.db.execute('PRAGMA journal_mode=WAL')
        self.db.execute('CREATE TABLE IF NOT EXISTS passage(seq INTEGER PRIMARY KEY AUTOINCREMENT, '
                        'binding TEXT NOT NULL, class_id INTEGER NOT NULL, observed_at INTEGER NOT NULL, direction TEXT, zone_id TEXT)')
        if not self._has_zones(self.db):
            self.db.execute('ALTER TABLE passage ADD COLUMN zone_id TEXT')
        self.last_minute = {}

    @staticmethod
    def _has_zones(db):
        return any(column[1] == 'zone_id' for column in db.execute('PRAGMA table_info(passage)'))

    def observe(self, binding, class_id, at, crossings, zones=()):
        minute = at // 60000
        coverage = self.last_minute.get(binding) != minute
        if not crossings and not coverage:
            return
        subjects = {None: class_id} if class_id is not None else {}
        subjects.update((zone['id'], zone['classId']) for zone in zones)
        records = [(binding, subjects[event.get('zoneId')], event['detectedAt'], event['direction'], event.get('zoneId'))
                   for event in crossings]
        if coverage:
            records.extend((binding, category, at, None, zone_id) for zone_id, category in subjects.items())
        with self.db:
            self.db.executemany('INSERT INTO passage(binding,class_id,observed_at,direction,zone_id) VALUES(?,?,?,?,?)', records)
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
            zone_column = 'zone_id' if cls._has_zones(db) else 'NULL'
            rows = db.execute(f'SELECT seq,binding,class_id,observed_at,direction,{zone_column} FROM passage ORDER BY seq LIMIT ?',
                              (cls.batch_size,))
            for seq, binding, class_id, at, direction, zone_id in rows:
                record = dict(seq=seq, bindingId=binding, classId=class_id, detectedAt=at)
                if zone_id:
                    record['zoneId'] = zone_id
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
