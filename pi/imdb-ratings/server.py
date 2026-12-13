#!/usr/bin/env python3
"""
Paxton's Playground: IMDb episode ratings for the app, served from the Raspberry Pi.

Every day at 4 AM it downloads IMDb's free public data files (title.ratings and title.episode,
for personal and non-commercial use) and builds a small database of every rated TV episode.
The app asks it for one show at a time:

    GET /api/shows/imdb/tt1234567/season-ratings   -> the show's episode ratings, by season
    GET /health                                    -> whether the data is loaded, and when

Only Python's standard library is used, so it runs in the plain python:3.12-slim image.
"""

import bisect
import gzip
import json
import os
import re
import sqlite3
import threading
import time
import urllib.request
from array import array
from datetime import datetime, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DATA_DIR = os.environ.get("DATA_DIR", "/app/data")
DB_PATH = os.path.join(DATA_DIR, "ratings.sqlite")
PORT = int(os.environ.get("PORT", "8095"))
REFRESH_HOUR = int(os.environ.get("REFRESH_HOUR", "4"))
RATINGS_URL = "https://datasets.imdbws.com/title.ratings.tsv.gz"
EPISODES_URL = "https://datasets.imdbws.com/title.episode.tsv.gz"
SHOW_PATH = re.compile(r"^/api/shows/imdb/tt(\d+)/season-ratings/?$")
MAX_VOTES = (1 << 22) - 1

refresh_lock = threading.Lock()


def log(message):
    print(f"{datetime.now():%Y-%m-%d %H:%M:%S} {message}", flush=True)


def download(url, path):
    request = urllib.request.Request(url, headers={"User-Agent": "paxtonsplayground-ratings/1.0"})
    with urllib.request.urlopen(request, timeout=120) as response, open(path, "wb") as out:
        while True:
            chunk = response.read(1 << 20)
            if not chunk:
                break
            out.write(chunk)


def tt_number(value):
    return int(value[2:]) if value.startswith("tt") and value[2:].isdigit() else None


def load_ratings(path):
    """Every rated title, packed as one sorted number each: id, rating x10 and votes."""
    packed = []
    with gzip.open(path, "rt", encoding="utf-8") as lines:
        next(lines, None)
        for line in lines:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3:
                continue
            number = tt_number(parts[0])
            if number is None:
                continue
            try:
                rating10 = int(round(float(parts[1]) * 10))
                votes = min(int(parts[2]), MAX_VOTES)
            except ValueError:
                continue
            packed.append((number << 29) | (rating10 << 22) | votes)
    packed.sort()
    return array("Q", packed)


def find_rating(packed, number):
    index = bisect.bisect_left(packed, number << 29)
    if index < len(packed) and packed[index] >> 29 == number:
        value = packed[index]
        return ((value >> 22) & 0x7F) / 10.0, value & MAX_VOTES
    return None


def refresh():
    if not refresh_lock.acquire(blocking=False):
        return
    try:
        os.makedirs(DATA_DIR, exist_ok=True)
        ratings_file = os.path.join(DATA_DIR, "title.ratings.tsv.gz")
        episodes_file = os.path.join(DATA_DIR, "title.episode.tsv.gz")
        temp_db = DB_PATH + ".new"
        started = time.time()
        log("Downloading IMDb data files")
        download(RATINGS_URL, ratings_file)
        download(EPISODES_URL, episodes_file)

        log("Reading ratings")
        packed = load_ratings(ratings_file)

        log("Building the episode database")
        if os.path.exists(temp_db):
            os.remove(temp_db)
        db = sqlite3.connect(temp_db)
        db.execute(
            "CREATE TABLE episodes (show INTEGER, season INTEGER, episode INTEGER,"
            " tconst INTEGER, rating REAL, votes INTEGER)"
        )
        batch = []
        count = 0
        with gzip.open(episodes_file, "rt", encoding="utf-8") as lines:
            next(lines, None)
            for line in lines:
                parts = line.rstrip("\n").split("\t")
                if len(parts) < 4 or not parts[2].isdigit() or not parts[3].isdigit():
                    continue
                episode_number = tt_number(parts[0])
                show_number = tt_number(parts[1])
                if episode_number is None or show_number is None:
                    continue
                found = find_rating(packed, episode_number)
                if found is None:
                    continue
                batch.append((show_number, int(parts[2]), int(parts[3]), episode_number, found[0], found[1]))
                if len(batch) >= 50000:
                    db.executemany("INSERT INTO episodes VALUES (?,?,?,?,?,?)", batch)
                    count += len(batch)
                    batch.clear()
        if batch:
            db.executemany("INSERT INTO episodes VALUES (?,?,?,?,?,?)", batch)
            count += len(batch)
        db.execute("CREATE INDEX episodes_show ON episodes (show, season, episode)")
        db.execute("CREATE TABLE info (updated TEXT)")
        db.execute("INSERT INTO info VALUES (?)", (datetime.now().isoformat(timespec="seconds"),))
        db.commit()
        db.close()
        os.replace(temp_db, DB_PATH)
        for path in (ratings_file, episodes_file):
            os.remove(path)
        log(f"Ready: {count} rated episodes in {time.time() - started:.0f} s")
    except Exception as error:  # keep serving the last good database
        log(f"Refresh failed: {error}")
    finally:
        refresh_lock.release()


def refresh_loop():
    if not os.path.exists(DB_PATH) or time.time() - os.path.getmtime(DB_PATH) > 26 * 3600:
        refresh()
    while True:
        now = datetime.now()
        next_run = now.replace(hour=REFRESH_HOUR, minute=0, second=0, microsecond=0)
        if next_run <= now:
            next_run += timedelta(days=1)
        time.sleep((next_run - now).total_seconds())
        refresh()


def show_ratings(show_number):
    db = sqlite3.connect(f"file:{DB_PATH}?mode=ro", uri=True)
    try:
        rows = db.execute(
            "SELECT season, episode, tconst, rating FROM episodes WHERE show = ? ORDER BY season, episode",
            (show_number,),
        ).fetchall()
    finally:
        db.close()
    seasons = {}
    for season, episode, tconst, rating in rows:
        seasons.setdefault(season, []).append({
            "season_number": season,
            "episode_number": episode,
            "vote_average": rating,
            "tconst": f"tt{tconst:07d}",
            "air_date": None,
        })
    return [{"episodes": seasons[key]} for key in sorted(seasons)]


class Handler(BaseHTTPRequestHandler):
    def send_json(self, status, body, cache_seconds=0):
        data = json.dumps(body).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        if cache_seconds:
            self.send_header("Cache-Control", f"public, max-age={cache_seconds}")
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        path = self.path.split("?", 1)[0]
        if path == "/health":
            updated = None
            if os.path.exists(DB_PATH):
                updated = datetime.fromtimestamp(os.path.getmtime(DB_PATH)).isoformat(timespec="seconds")
            self.send_json(200, {"ok": updated is not None, "updated": updated})
            return
        match = SHOW_PATH.match(path)
        if not match:
            self.send_json(404, {"error": "not found"})
            return
        if not os.path.exists(DB_PATH):
            self.send_json(503, {"error": "ratings are still loading"})
            return
        try:
            self.send_json(200, show_ratings(int(match.group(1))), cache_seconds=3600)
        except Exception as error:
            log(f"Lookup failed: {error}")
            self.send_json(500, {"error": "lookup failed"})

    def log_message(self, format, *args):
        pass  # keep the log to refreshes and errors


if __name__ == "__main__":
    threading.Thread(target=refresh_loop, daemon=True).start()
    log(f"Listening on port {PORT}")
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
