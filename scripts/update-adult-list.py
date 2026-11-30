#!/usr/bin/env python3
"""Builds app/src/main/assets/adult_domains.txt.gz from the StevenBlack 'porn-only' hosts list (MIT).
Run by CI before each build; if the download fails the committed copy is kept."""
import gzip, sys, urllib.request, pathlib
URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts"
out = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/adult_domains.txt.gz"
src = sys.argv[1] if len(sys.argv) > 1 else None
try:
    text = open(src).read() if src else urllib.request.urlopen(URL, timeout=60).read().decode("utf-8", "replace")
except Exception as e:
    print("download failed, keeping existing list:", e); sys.exit(0)
doms = set()
for line in text.splitlines():
    p = line.split("#")[0].split()
    if len(p) >= 2 and p[0] in ("0.0.0.0", "127.0.0.1"):
        d = p[1].strip().lower().rstrip(".")
        if d.startswith("www."): d = d[4:]
        if "." in d and d not in ("localhost", "0.0.0.0"): doms.add(d)
if len(doms) < 10000:
    print("list suspiciously small (%d), keeping existing" % len(doms)); sys.exit(0)
# Drop subdomains whose parent is already listed (the app matches parents too).
keep = sorted(d for d in doms if not any(".".join(d.split(".")[i:]) in doms for i in range(1, d.count("."))))
with gzip.open(out, "wt", encoding="utf-8", compresslevel=9) as f:
    f.write("\n".join(keep) + "\n")
print("adult domains:", len(keep), "->", out, out.stat().st_size, "bytes")
