#!/usr/bin/env python3
"""
Checks the files written by the SamplesExport test with exiftool, Pillow and ffmpeg:
the new values are where they should be, removed data is really gone, and the picture / video
streams are bit-for-bit the same as before.

    SAMPLES_DIR=/path/to/samples ./gradlew testDebugUnitTest --tests '*SamplesExport'
    python3 tools/check_samples.py /path/to/samples app/build/samples-out
"""
import json, os, subprocess, sys, hashlib
from collections import defaultdict

SRC, OUT = sys.argv[1], sys.argv[2]
rows = [l.split("\t") for l in open(os.path.join(OUT, "manifest.tsv"), encoding="utf-8").read().splitlines()]
ATH = (37.971536, 23.725750); SW = (-33.856784, -151.215297)
IMG = {"JPEG", "PNG", "WEBP", "HEIF", "AVIF", "TIFF", "DNG"}
VID = {"MP4", "MOV", "GP3"}

def et(paths):
    out = {}
    for i in range(0, len(paths), 200):
        r = subprocess.run(["exiftool", "-j", "-n", "-a", "-G1", "-api", "LargeFileSupport=1", "-All", "-Validate", "-Warning"] + paths[i:i+200],
                           capture_output=True, text=True)
        for d in json.loads(r.stdout or "[]"):
            out[d["SourceFile"]] = d
    return out

def warnings(paths):
    out = defaultdict(set)
    for i in range(0, len(paths), 200):
        r2 = subprocess.run(["exiftool", "-a", "-s", "-G1", "-Warning", "-Validate"] + paths[i:i+200], capture_output=True, text=True)
        cur = None
        for line in r2.stdout.splitlines():
            if line.startswith("======== "): cur = line[9:]; continue
            if cur is None and len(paths[i:i+200]) == 1: cur = paths[i]
            if line.startswith("[ExifTool]") and line.split(":", 1)[0].split()[-1] == "Warning" and cur:
                w = line.split(":", 1)[1].strip()
                if "Not decoding some large" not in w: out[cur].add(w)
    return out

def pixels(p):
    try:
        from PIL import Image
        import pillow_heif; pillow_heif.register_heif_opener()
        im = Image.open(p); im.load()
        return hashlib.md5(im.tobytes()).hexdigest()
    except Exception as e:
        return "ERR " + str(e)[:80]

def streams(p):
    r = subprocess.run(["ffmpeg", "-v", "error", "-i", p, "-map", "0:v?", "-map", "0:a?", "-c", "copy", "-f", "md5", "-"], capture_output=True, text=True)
    return r.stdout.strip() if r.returncode == 0 else "ERR " + r.stderr[:120]

def gps_of(d):
    for la, lo in (("Composite:GPSLatitude", "Composite:GPSLongitude"),):
        if la in d and lo in d:
            return float(d[la]), float(d[lo])
    return None

def has_gps(d):
    keys = [k for k in d if any(s in k for s in ("GPSLatitude", "GPSLongitude", "GPSCoordinates", "GPSPosition", "LocationInformation", "Location-")) or k.endswith(":Location")]
    return keys

problems = defaultdict(list)
todo = [r for r in rows if r[2] in IMG | VID and not r[4]]
for r in rows:
    if r[4]:
        problems[r[0]].append(f"{r[1]}: ERROR {r[4]}")
orig = et(sorted({os.path.join(SRC, r[1]) for r in todo}))
outs = et([os.path.join(OUT, r[0], r[1]) for r in todo])
pix_cache = {}
warn_o = warnings(sorted({os.path.join(SRC, r[1]) for r in todo}))
warn_n = warnings([os.path.join(OUT, r[0], r[1]) for r in todo])
for scen, rel, fmt, changed, err, ms, gps, taken, author in todo:
    o = orig.get(os.path.join(SRC, rel), {})
    n = outs.get(os.path.join(OUT, scen, rel))
    tag = f"{rel} [{fmt}]"
    if n is None:
        problems[scen].append(f"{tag}: exiftool could not read result"); continue
    ow = warn_o.get(os.path.join(SRC, rel), set()); nw = warn_n.get(os.path.join(OUT, scen, rel), set())
    new_warn = [w for w in nw - ow if "Validate" not in w and "Unknown" not in w]
    if new_warn: problems[scen].append(f"{tag}: new warnings {sorted(new_warn)[:4]}")
    if scen in ("gps", "gps2", "all"):
        want = SW if scen == "gps2" else ATH
        g = gps_of(n)
        if not g or abs(g[0] - want[0]) > 1e-4 or abs(g[1] - want[1]) > 1e-4:
            problems[scen].append(f"{tag}: exiftool GPS {g}")
    if scen in ("nogps", "strip"):
        left = has_gps(n)
        if left: problems[scen].append(f"{tag}: GPS still there {left[:4]}")
    if scen == "text" and fmt in IMG:
        a = n.get("IFD0:Artist")
        if a != "Γιώργος Παπαδόπουλος": problems[scen].append(f"{tag}: Artist={a!r}")
    if scen == "date":
        if fmt in IMG:
            v = n.get("ExifIFD:DateTimeOriginal")
            if v != "2024:08:15 19:30:05": problems[scen].append(f"{tag}: DateTimeOriginal={v!r}")
        else:
            v = n.get("QuickTime:CreateDate")
            if v != "2024:08:15 16:30:05": problems[scen].append(f"{tag}: CreateDate={v!r}")
    if scen == "strip" and fmt in IMG - {"DNG", "TIFF"}:
        if n.get("IFD0:Make") or n.get("IFD0:Model"): problems[scen].append(f"{tag}: Make/Model left")
        if o.get("IFD0:Orientation", 1) != n.get("IFD0:Orientation", 1) and fmt in ("JPEG", "PNG", "WEBP"):
            problems[scen].append(f"{tag}: orientation {o.get('IFD0:Orientation')} -> {n.get('IFD0:Orientation')}")
    # Maker notes must decode to the same values (they often hold absolute offsets).
    if scen not in ("strip", "text", "all") and fmt in IMG:
        groups = ("Canon", "Nikon", "Sony", "Panasonic", "Olympus", "FujiFilm", "Samsung", "Apple", "Pentax", "DJI", "Casio", "Ricoh", "Kodak", "Minolta", "Leica", "Sigma", "Google", "MakerNotes")
        mo = {k: v for k, v in o.items() if k.split(":")[0].startswith(groups) and k.split(":")[0] not in ("Composite",)}
        mn = {k: v for k, v in n.items() if k.split(":")[0].startswith(groups) and k.split(":")[0] not in ("Composite",)}
        diff = [k for k in mo if mn.get(k) != mo[k] and "Location" not in k]
        if diff: problems[scen].append(f"{tag}: MAKER NOTES CHANGED {diff[:5]}")
    # Content unchanged
    src = os.path.join(SRC, rel); dst = os.path.join(OUT, scen, rel)
    if fmt in ("JPEG", "PNG", "WEBP", "HEIF", "AVIF", "TIFF"):
        if src not in pix_cache: pix_cache[src] = pixels(src)
        a, b = pix_cache[src], pixels(dst)
        if not a.startswith("ERR") and a != b: problems[scen].append(f"{tag}: PIXELS CHANGED ({b[:40]})")
    if fmt in VID:
        if src not in pix_cache: pix_cache[src] = streams(src)
        a, b = pix_cache[src], streams(dst)
        if not a.startswith("ERR") and a != b: problems[scen].append(f"{tag}: STREAMS CHANGED ({b[:60]})")

total = len(rows)
print(f"{total} edits, {len(todo)} checked")
for s, ps in sorted(problems.items()):
    print(f"\n== {s}: {len(ps)} problems")
    for p in ps[:40]: print("  ", p)
if not problems: print("ALL GOOD")
