#!/usr/bin/env python3
"""Maya AI - verified YouTube uploader (run on GitHub Actions only).

Required environment variables:
  YT_CLIENT_ID, YT_CLIENT_SECRET, YT_REFRESH_TOKEN  (OAuth 2.0 refresh-token flow)
  VIDEO_FILE                                         (path to verified video)
  TITLE, DESCRIPTION, PRIVACY (private|unlisted|public)
Optional:
  TAGS (comma separated), CATEGORY_ID (default 22), THUMBNAIL (image path),
  CONFIRM_PUBLIC (must be YES when PRIVACY=public)
"""
import json
import os
import sys
from pathlib import Path

PRIVACY = os.environ.get("PRIVACY", "private").strip().lower()
CONFIRM_PUBLIC = os.environ.get("CONFIRM_PUBLIC", "NO").strip().upper()


def fail(message: str) -> None:
    print(f"::error::{message}", file=sys.stderr)
    sys.exit(1)


def main() -> None:
    if PRIVACY not in {"private", "unlisted", "public"}:
        fail(f"Invalid PRIVACY value: {PRIVACY}")
    if PRIVACY == "public" and CONFIRM_PUBLIC != "YES":
        fail("Public upload blocked: confirm_public=YES is required.")

    for key in ("YT_CLIENT_ID", "YT_CLIENT_SECRET", "YT_REFRESH_TOKEN"):
        if not os.environ.get(key, "").strip():
            fail(f"Missing required secret/environment variable: {key}")

    video_path = Path(os.environ.get("VIDEO_FILE", "")).resolve()
    if not video_path.is_file() or video_path.stat().st_size < 10_240:
        fail(f"Video file missing or too small: {video_path}")

    title = os.environ.get("TITLE", "Maya AI Video").strip()[:95]
    description = os.environ.get("DESCRIPTION", "Created by Maya AI automation.").strip()[:4800]
    tags = [t.strip() for t in os.environ.get("TAGS", "").split(",") if t.strip()][:15]
    category_id = os.environ.get("CATEGORY_ID", "22").strip()

    try:
        from google.oauth2.credentials import Credentials
        from googleapiclient.discovery import build
        from googleapiclient.errors import HttpError
        from googleapiclient.http import MediaFileUpload
    except ImportError as exc:
        fail(f"Google API client libraries are not installed: {exc}")

    credentials = Credentials(
        None,
        refresh_token=os.environ["YT_REFRESH_TOKEN"],
        token_uri="https://oauth2.googleapis.com/token",
        client_id=os.environ["YT_CLIENT_ID"],
        client_secret=os.environ["YT_CLIENT_SECRET"],
        scopes=["https://www.googleapis.com/auth/youtube.upload"],
    )
    youtube = build("youtube", "v3", credentials=credentials, cache_discovery=False)

    body = {
        "snippet": {
            "title": title,
            "description": description,
            "tags": tags,
            "categoryId": category_id,
            "defaultLanguage": "hi",
            "defaultAudioLanguage": "hi",
        },
        "status": {
            "privacyStatus": PRIVACY,
            "selfDeclaredMadeForKids": False,
        },
    }

    try:
        media = MediaFileUpload(str(video_path), chunksize=-1, resumable=True)
        request = youtube.videos().insert(part="snippet,status", body=body, media_body=media)
        response = None
        while response is None:
            status, response = request.next_chunk()
            if status is not None:
                print(f"Upload progress: {int(status.progress() * 100)}%")
        video_id = response.get("id")
    except HttpError as exc:
        fail(f"YouTube upload failed: {exc}")
    except Exception as exc:  # noqa: BLE001 - surface any upload failure clearly
        fail(f"YouTube upload failed: {exc}")

    thumbnail = os.environ.get("THUMBNAIL", "").strip()
    thumb_status = "skipped"
    if thumbnail and Path(thumbnail).is_file():
        try:
            youtube.thumbnails().set(
                videoId=video_id,
                media_body=MediaFileUpload(thumbnail),
            ).execute()
            thumb_status = "uploaded"
        except Exception as exc:  # noqa: BLE001
            thumb_status = f"failed: {exc}"

    result = {
        "video_id": video_id,
        "video_url": f"https://youtu.be/{video_id}",
        "privacy_status": PRIVACY,
        "thumbnail": thumb_status,
    }
    out_dir = video_path.parent
    (out_dir / "upload_result.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps(result))


if __name__ == "__main__":
    main()
