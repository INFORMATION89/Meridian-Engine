#!/usr/bin/env python3
"""Records a redacted SMN fixture (S5c). Manual workflow only, never on push or pull request.

Writes two files into the output directory given as the first argument:
  cap.php.xml     the Atom feed, trimmed to its 5 newest <entry> elements
  newest_cap.xml  the newest CAP message with every <parameter> and <contact> element removed
                  (SMN's messages name the forecasters who wrote them)
Nothing else is altered: the redaction removes text blocks and leaves every other byte as served.
Prints only counts, never any feed or message text.
"""
import pathlib
import re
import sys
import urllib.request

FEED = "https://smn.conagua.gob.mx/tools/PHP/feedsmn/cap.php"
HOST_PREFIX = "https://smn.conagua.gob.mx/"
UA = "Meridian/0.1.0 (+https://github.com/INFORMATION89/Meridian-Engine)"
KEEP = 5

ENTRY = re.compile(r"<entry\b.*?</entry\s*>", re.DOTALL)
UPDATED = re.compile(r"<updated\b[^>]*>\s*([^<\s]+)\s*</updated\s*>")
HREF = re.compile(r'<link\b[^>]*type="application/cap\+xml"[^>]*>', re.DOTALL)
HREF_ATTR = re.compile(r'href="([^"]+)"')
# Elements to remove from the message, with an optional namespace prefix, also when empty.
REMOVE = [re.compile(rf"<(?:\w+:)?{name}\b[^>]*?/>|<((?:\w+:)?{name})\b[^>]*>.*?</\1\s*>", re.DOTALL) for name in ("parameter", "contact")]


def get(url):
    request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/xml"})
    with urllib.request.urlopen(request, timeout=30) as response:
        return response.read(3_000_000).decode("utf-8")


def main(out_dir):
    feed = get(FEED)
    entries = [(m, UPDATED.search(m.group(0))) for m in ENTRY.finditer(feed)]
    entries = [(m, u.group(1)) for m, u in entries if u]
    if len(entries) < 1:
        print("RESULT: feed has no usable entries")
        return 1
    newest = sorted(entries, key=lambda e: e[1], reverse=True)[:KEEP]
    keep_spans = {m.span() for m, _ in newest}
    trimmed, last = [], 0
    for m in ENTRY.finditer(feed):
        if m.span() not in keep_spans:
            trimmed.append(feed[last:m.start()])
            last = m.end()
    trimmed.append(feed[last:])
    trimmed_feed = "".join(trimmed)

    link = HREF.search(newest[0][0].group(0))
    href = HREF_ATTR.search(link.group(0)).group(1) if link else ""
    if not href.startswith(HOST_PREFIX):
        print("RESULT: newest entry has no SMN message link")
        return 1
    message = get(href)
    removed = 0
    for pattern in REMOVE:
        message, n = pattern.subn("", message)
        removed += n
    if re.search(r"<(?:\w+:)?(parameter|contact)\b", message):
        print("RESULT: redaction incomplete")
        return 1

    # The 20 newest messages (what one Meridian read downloads), redacted the same way, for diagnosis.
    extra = []
    ordered = sorted(entries, key=lambda e: e[1], reverse=True)[:20]
    for n, (entry, _) in enumerate(ordered):
        l = HREF.search(entry.group(0))
        h = HREF_ATTR.search(l.group(0)).group(1) if l else ""
        if not h.startswith(HOST_PREFIX):
            continue
        try:
            text = get(h)
        except Exception as error:  # report the kind of failure only
            print(f"message {n}: {type(error).__name__}")
            continue
        for pattern in REMOVE:
            text, _count = pattern.subn("", text)
        extra.append((f"msg-{n:02d}.xml", text))

    out = pathlib.Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    (out / "cap.php.xml").write_text(trimmed_feed, encoding="utf-8", newline="")
    (out / "newest_cap.xml").write_text(message, encoding="utf-8", newline="")
    for name, text in extra:
        (out / name).write_text(text, encoding="utf-8", newline="")
    print(f"extra messages saved: {len(extra)}")
    print(f"feed: entries_kept={len(newest)} of {len(entries)} bytes={len(trimmed_feed.encode())}")
    print(f"message: elements_removed={removed} bytes={len(message.encode())}")
    return 0


sys.exit(main(sys.argv[1]))
