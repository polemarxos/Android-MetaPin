#!/usr/bin/env python3
"""Makes the small test files in app/src/test/resources/fixtures (needs Pillow, pillow-heif, ffmpeg)."""
import os, subprocess, sys, io, struct
from PIL import Image, ImageDraw
import pillow_heif
pillow_heif.register_heif_opener()

OUT = sys.argv[1] if len(sys.argv) > 1 else "app/src/test/resources/fixtures"
os.makedirs(OUT, exist_ok=True)

def picture(w=96, h=64, alpha=False):
    im = Image.new("RGBA" if alpha else "RGB", (w, h), (30, 120, 200, 255) if alpha else (30, 120, 200))
    d = ImageDraw.Draw(im)
    d.ellipse((10, 10, 50, 50), fill=(250, 200, 40, 180) if alpha else (250, 200, 40))
    d.rectangle((55, 20, 90, 60), fill=(200, 40, 60, 255) if alpha else (200, 40, 60))
    return im

def exif_bytes(gps=True, orientation=6):
    e = Image.Exif()
    e[0x010F] = "TestMake"; e[0x0110] = "TestModel 1"; e[0x0112] = orientation; e[0x0131] = "fixture"
    e[0x0132] = "2023:05:01 10:11:12"; e[0x013B] = "Old Author"
    ex = e.get_ifd(0x8769)
    ex[0x9003] = "2023:05:01 10:11:12"; ex[0x9004] = "2023:05:01 10:11:12"; ex[0x9011] = "+03:00"
    ex[0x829D] = 1.8; ex[0x8827] = 100
    if gps:
        g = e.get_ifd(0x8825)
        g[0] = b"\x02\x02\x00\x00"; g[1] = "N"; g[2] = (40.0, 26.0, 46.302); g[3] = "W"; g[4] = (79.0, 58.0, 56.0)
        g[5] = b"\x00"; g[6] = 120.5
    return e.tobytes()

XMP = ('<?xpacket begin="\ufeff" id="W5M0MpCehiHzreSzNTczkc9d"?><x:xmpmeta xmlns:x="adobe:ns:meta/">'
       '<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description rdf:about="" '
       'xmlns:exif="http://ns.adobe.com/exif/1.0/" xmlns:photoshop="http://ns.adobe.com/photoshop/1.0/" '
       'xmlns:dc="http://purl.org/dc/elements/1.1/" exif:GPSLatitude="40,26.771700N" exif:GPSLongitude="79,58.933333W" '
       'photoshop:City="Pittsburgh"><dc:creator><rdf:Seq><rdf:li>Old Author</rdf:li></rdf:Seq></dc:creator>'
       '</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end="w"?>')

def save(name, fn):
    p = os.path.join(OUT, name); fn(p); print(name, os.path.getsize(p))

im = picture()
save("plain.jpg", lambda p: im.save(p, quality=80))
save("exif.jpg", lambda p: im.save(p, quality=80, exif=exif_bytes(), xmp=XMP.encode()))
save("plain.png", lambda p: im.save(p))
save("exif.png", lambda p: im.save(p, exif=exif_bytes(), xmp=XMP.encode()))
save("lossy.webp", lambda p: im.save(p, quality=70))
save("lossless_alpha.webp", lambda p: picture(alpha=True).save(p, lossless=True))
save("exif.webp", lambda p: im.save(p, quality=70, exif=exif_bytes()))
save("plain.heic", lambda p: im.save(p, quality=60))
save("exif.heic", lambda p: im.save(p, quality=60, exif=exif_bytes(), xmp=XMP.encode()))
save("exif.avif", lambda p: im.save(p, quality=60, exif=exif_bytes()))
save("plain.avif", lambda p: im.save(p, quality=60))
save("exif.tif", lambda p: im.save(p, exif=exif_bytes()))

def ff(args, name):
    p = os.path.join(OUT, name)
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=size=64x48:rate=10:duration=1",
                    "-f", "lavfi", "-i", "sine=frequency=440:duration=1"] + args + [p], check=True)
    print(name, os.path.getsize(p))

ff(["-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
    "-metadata", "location=+40.4462-079.9822/", "-metadata", "creation_time=2023-05-01T07:11:12Z"], "gps.mp4")
ff(["-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "-movflags", "+faststart",
    "-metadata", "creation_time=2023-05-01T07:11:12Z"], "faststart.mp4")
ff(["-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
    "-metadata", "creation_time=2023-05-01T07:11:12Z", "-movflags", "+faststart+use_metadata_tags",
    "-metadata", "com.apple.quicktime.location.ISO6709=+40.4462-079.9822+100.000/",
    "-metadata", "com.apple.quicktime.creationdate=2023-05-01T10:11:12+0300",
    "-metadata", "com.apple.quicktime.make=Apple"], "apple.mov")
ff(["-c:v", "mpeg4", "-c:a", "aac", "-ar", "16000", "-shortest", "-f", "3gp"], "plain.3gp")
ff(["-c:v", "libvpx", "-c:a", "libvorbis", "-shortest", "-metadata", "title=Fixture"], "plain.webm")

# A motion photo: JPEG with an MP4 appended (as Android cameras do).
with open(os.path.join(OUT, "exif.jpg"), "rb") as a, open(os.path.join(OUT, "gps.mp4"), "rb") as b:
    data = a.read() + b.read()
open(os.path.join(OUT, "motion.jpg"), "wb").write(data)
print("motion.jpg", len(data))
