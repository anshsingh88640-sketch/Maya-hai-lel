#!/usr/bin/env python3
"""Maya AI - heavy automation repo research worker (GitHub Actions).

Searches GitHub for high-star, permissively licensed repositories for each Maya team:
YouTube automation, coding agents, emotion understanding, and human-like voice/TTS.
Outputs reports/repo_research.json and reports/repo_research.md.
"""
import json
import os
import sys
import urllib.parse
import urllib.request
from pathlib import Path

API = "https://api.github.com/search/repositories"
ALLOWED_LICENSES = {"MIT", "Apache-2.0", "BSD-3-Clause", "BSD-2-Clause", "ISC", "MPL-2.0"}
TEAMS = {
    "youtube_automation": "youtube automation agent",
    "coding_team": "autonomous coding agent",
    "emotion_team": "emotion sentiment analysis lexicon",
    "voice_team": "on-device text to speech android",
}


def search(query: str, token: str = "") -> list[dict]:
    params = urllib.parse.urlencode({"q": f"{query} stars:>200", "sort": "stars", "order": "desc", "per_page": 8})
    req = urllib.request.Request(f"{API}?{params}", headers={
        "Accept": "application/vnd.github+json",
        "User-Agent": "MayaAI-RepoResearch/1.0",
    })
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(req, timeout=25) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    results = []
    for item in data.get("items", []):
        lic = (item.get("license") or {}).get("spdx_id") or "NONE"
        results.append({
            "full_name": item["full_name"],
            "url": item["html_url"],
            "stars": item.get("stargazers_count", 0),
            "license": lic,
            "license_ok": lic in ALLOWED_LICENSES,
            "archived": bool(item.get("archived")),
            "language": item.get("language") or "Unknown",
            "description": (item.get("description") or "")[:180],
            "updated_at": item.get("pushed_at", ""),
        })
    return results


def main() -> None:
    token = os.environ.get("GITHUB_TOKEN", "").strip()
    report: dict[str, list[dict]] = {}
    for team, query in TEAMS.items():
        try:
            report[team] = search(query, token)
        except Exception as exc:  # noqa: BLE001
            print(f"::warning::Search failed for {team}: {exc}", file=sys.stderr)
            report[team] = []

    out_dir = Path("reports")
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "repo_research.json").write_text(json.dumps(report, indent=2), encoding="utf-8")

    lines = ["# Maya AI - Automated Repo Research", ""]
    for team, items in report.items():
        lines.append(f"## {team}")
        lines.append("")
        lines.append("| Repo | Stars | License | License OK | Language |")
        lines.append("|---|---:|---|---|---|")
        for item in items:
            lines.append(
                f"| [{item['full_name']}]({item['url']}) | {item['stars']} | {item['license']} | "
                f"{'yes' if item['license_ok'] and not item['archived'] else 'no'} | {item['language']} |"
            )
        lines.append("")
    (out_dir / "repo_research.md").write_text("\n".join(lines), encoding="utf-8")
    print(f"Wrote {out_dir / 'repo_research.md'}")


if __name__ == "__main__":
    main()
