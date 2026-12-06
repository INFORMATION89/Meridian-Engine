#!/usr/bin/env python3
"""Manual probe of SMN's CAP feed from a CI runner (S5). Never run on push or pull request.

Requests the feed and the newest message once, with Meridian's normal User-Agent and no other
header tricks. Prints only the HTTP status, content type, byte count and whether the body is
CAP 1.2 / an Atom feed. Nothing downloaded is written to disk or printed.
"""
import re
import sys
import urllib.request

FEED = "https://smn.conagua.gob.mx/tools/PHP/feedsmn/cap.php"
UA = "Meridian/0.1.0 (+https://github.com/INFORMATION89/Meridian-Engine)"
CAP_NS = "urn:oasis:names:tc:emergency:cap:1.2"


def get(url):
    request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/xml"})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.status, response.headers.get("Content-Type", "?"), response.read(2_000_001)
    except urllib.error.HTTPError as error:
        return error.code, error.headers.get("Content-Type", "?"), b""
    except Exception as error:  # report the kind of failure only
        return 0, type(error).__name__, b""


def report(label, status, content_type, body, kind):
    print(f"{label}: status={status} content_type={content_type} bytes={len(body)} {kind}")


def main():
    status, ctype, body = get(FEED)
    text = body.decode("utf-8", "replace")
    is_atom = "<feed" in text[:2000] and "w3.org/2005/Atom" in text[:2000]
    report("feed", status, ctype, body, f"atom_feed={is_atom}")
    links = re.findall(r'href="(https://smn\.conagua\.gob\.mx/[^"]+_cap\.xml)"', text)
    if not is_atom or not links:
        print("RESULT: feed unusable")
        return 1
    status, ctype, body = get(links[0])
    text = body.decode("utf-8", "replace")
    is_cap = "<alert" in text[:2000] and CAP_NS in text[:2000]
    report("message", status, ctype, body, f"cap_1_2={is_cap}")
    print("RESULT:", "cap message downloaded" if is_cap else "message is not CAP (server answered with something else)")
    return 0 if is_cap else 1


sys.exit(main())
