#!/usr/bin/env python3
"""Checks the /open_from_hf page and the two domain-association files.

  python3 homepage/tests/check-site.py --dir /tmp/hp-build          # a built site (hugo --destination /tmp/hp-build)
  python3 homepage/tests/check-site.py --url https://www.llamatik.com   # the deployed site

Exit code 0 only if every check passes. "pending" items (no signing fingerprints published yet) are reported
and make a --url run fail, because Android cannot verify the domain without them.
"""
import argparse
import json
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ANDROID_PACKAGE = "com.llamatik.app.android"
IOS_BUNDLE = "com.llamatik.app.ios"
failures, pending = [], []


def check(ok, message):
    print(("ok      " if ok else "FAILED  ") + message)
    if not ok:
        failures.append(message)


def validate_assetlinks(text, require_fingerprints):
    try:
        data = json.loads(text)
    except ValueError as e:
        check(False, f"assetlinks.json is valid JSON ({e})")
        return
    check(True, "assetlinks.json is valid JSON")
    targets = [d.get("target", {}) for d in data if "delegate_permission/common.handle_all_urls" in d.get("relation", [])]
    mine = [t for t in targets if t.get("namespace") == "android_app" and t.get("package_name") == ANDROID_PACKAGE]
    check(len(mine) == 1, f"assetlinks.json names {ANDROID_PACKAGE} once")
    prints = mine[0].get("sha256_cert_fingerprints", []) if mine else []
    check(all(re.fullmatch(r"([0-9A-F]{2}:){31}[0-9A-F]{2}", p) for p in prints), "every fingerprint is a SHA-256 in AA:BB:... form")
    if not prints:
        pending.append("assetlinks.json has no signing certificate fingerprints yet")
        print("pending  assetlinks.json lists no certificate fingerprints, so Android cannot verify the domain yet")
        if require_fingerprints:
            check(False, "assetlinks.json lists at least one certificate fingerprint")


def validate_aasa(text):
    try:
        data = json.loads(text)
    except ValueError as e:
        check(False, f"apple-app-site-association is valid JSON ({e})")
        return
    check(True, "apple-app-site-association is valid JSON")
    details = data.get("applinks", {}).get("details", [])
    ids = [i for d in details for i in d.get("appIDs", [])]
    check(any(re.fullmatch(r"[A-Z0-9]{10}\." + re.escape(IOS_BUNDLE), i) for i in ids), f"an appID is <TeamID>.{IOS_BUNDLE}")
    paths = [c.get("/") for d in details for c in d.get("components", [])]
    check(paths == ["/open_from_hf"], "only /open_from_hf is associated")
    pbx = ROOT / "iosApp/Llamatik.xcodeproj/project.pbxproj"
    if pbx.exists():
        team = re.search(r"DEVELOPMENT_TEAM = (\w+);", pbx.read_text()).group(1)
        check(f"{team}.{IOS_BUNDLE}" in ids, "the Team ID matches the Xcode project")


def check_page(html):
    check("ohfModel" in html and "open-from-hf.js" in html, "the landing page and its script are present")
    check("noindex" in html, "the landing page is not indexed")
    check("javascript:" not in html.lower().replace("requires javascript", ""), "no javascript: links")


def run_dir(directory):
    d = Path(directory)
    page = d / "open_from_hf.html"
    check(page.exists(), "open_from_hf.html exists, so /open_from_hf is served directly (no redirect to a folder)")
    if page.exists():
        check_page(page.read_text())
    for lang in ["es", "ca", "fr", "de", "it", "pt", "ru", "zh", "ja", "hi", "fa"]:
        check((d / lang / "open_from_hf" / "index.html").exists(), f"the {lang} page exists")
    al, aa = d / ".well-known/assetlinks.json", d / ".well-known/apple-app-site-association"
    check(al.exists() and aa.exists(), "both association files are in the site root")
    if al.exists():
        validate_assetlinks(al.read_text(), require_fingerprints=False)
    if aa.exists():
        validate_aasa(aa.read_text())
    check(not (d / ".well-known/apple-app-site-association.json").exists(), "the Apple file has no .json extension")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


def fetch(url):
    opener = urllib.request.build_opener(NoRedirect)
    try:
        with opener.open(url, timeout=20) as r:
            return r.status, r.headers, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.headers, ""


def run_url(base):
    base = base.rstrip("/")
    status, headers, body = fetch(base + "/open_from_hf?model=Qwen/Qwen3-4B-GGUF&file=Qwen3-4B-Q4_K_M.gguf")
    check(status == 200, f"/open_from_hf answers 200 without a redirect (got {status})")
    if status == 200:
        check_page(body)
    for name, validate in (("assetlinks.json", lambda t: validate_assetlinks(t, True)), ("apple-app-site-association", validate_aasa)):
        status, headers, body = fetch(f"{base}/.well-known/{name}")
        check(status == 200, f"/.well-known/{name} answers 200 without a redirect or authentication (got {status})")
        if status == 200:
            ctype = headers.get("Content-Type", "")
            if "json" in ctype:
                check(True, f"{name} is served as {ctype}")
            else:
                print(f"warning  {name} is served as {ctype!r}; Apple recommends application/json. Verify Universal Links on a device.")
            validate(body)
    status, headers, _ = fetch("https://llamatik.com/")
    print(f"info     https://llamatik.com/ answers {status} (the apex must send people to www; links use www only)")


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    g = p.add_mutually_exclusive_group(required=True)
    g.add_argument("--dir")
    g.add_argument("--url")
    a = p.parse_args()
    run_dir(a.dir) if a.dir else run_url(a.url)
    print(f"\n{len(failures)} failed, {len(pending)} pending")
    sys.exit(1 if failures else 0)
