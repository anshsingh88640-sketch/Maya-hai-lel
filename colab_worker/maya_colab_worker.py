"""
Maya AI — Google Colab (Tesla T4 GPU) Companion Video Worker
============================================================
Matches Maya Android's `RemoteWorkerBridgeClient` contract exactly:
  - GET  /health           -> GPU & engine readiness check
  - POST /dispatch         -> Accepts DailyVideoPlan JSON (`auto_upload` strictly False)
  - GET  /jobs/{job_id}    -> Live polling progress (0..100%), stage & download_url
  - GET  /files/{filename} -> Streams finished H.264/AAC MP4 directly to phone Gallery

Integrates:
  1. coqui-ai/TTS                (Neural voiceover synthesis)
  2. harry0703/MoneyPrinterTurbo (Automated video generation)
  3. RayVentura/ShortGPT         (Vertical Shorts pacing & assembly)
  4. ColinGPT9/clips-studio      (Smart clipping / editing hooks)
  + FFmpeg subtitle burn-in & final MP4 encoding (faststart for mobile streaming).

Run inside Google Colab on a Tesla T4 GPU runtime (Runtime -> Change runtime type -> T4 GPU).
Never hardcode secrets — set NGROK_AUTHTOKEN / PEXELS_API_KEY in Colab Secrets or env vars.
"""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import threading
import time
import uuid
from pathlib import Path
from typing import Any, Dict, List, Optional

from fastapi import BackgroundTasks, FastAPI, HTTPException
from fastapi.responses import FileResponse, JSONResponse
from pydantic import BaseModel, Field

# ---------------------------------------------------------------------------
# Workspace & Repo Paths (kept strictly on Colab — NEVER inside Android APK)
# ---------------------------------------------------------------------------
WORK_ROOT = Path(os.environ.get("MAYA_WORKER_ROOT", "/content/maya_worker"))
REPOS_DIR = WORK_ROOT / "repos"
JOBS_DIR = WORK_ROOT / "jobs"
OUTPUT_DIR = WORK_ROOT / "outputs"
for _d in (REPOS_DIR, JOBS_DIR, OUTPUT_DIR):
    _d.mkdir(parents=True, exist_ok=True)

REPO_MAP = {
    "money_printer_turbo": REPOS_DIR / "MoneyPrinterTurbo",
    "short_gpt": REPOS_DIR / "ShortGPT",
    "clips_studio": REPOS_DIR / "clips-studio",
    "coqui_tts": REPOS_DIR / "TTS",
}

app = FastAPI(title="Maya AI Colab T4 Worker", version="1.0.0")

_jobs_lock = threading.Lock()
_jobs: Dict[str, Dict[str, Any]] = {}
_public_base_url: str = os.environ.get("MAYA_PUBLIC_BASE_URL", "").rstrip("/")


# ---------------------------------------------------------------------------
# Request / Response Models (exact match with RemoteWorkerBridgeClient.kt)
# ---------------------------------------------------------------------------
class DispatchRequest(BaseModel):
    task: str = Field(default="money_printer_turbo")
    plan_id: str = Field(default="")
    date: str = Field(default="")
    topic: str = Field(default="")
    format: str = Field(default="shorts")
    language: str = Field(default="hinglish")
    humanized_script: str = Field(default="")
    script: str = Field(default="")
    hook_3s: str = Field(default="")
    voice_config: Dict[str, Any] = Field(default_factory=dict)
    video_style_config: Dict[str, Any] = Field(default_factory=dict)
    aspect_ratio: str = Field(default="9:16")
    duration_target_seconds: int = Field(default=48)
    title_options: List[str] = Field(default_factory=list)
    output_filename: str = Field(default="")
    auto_upload: bool = Field(default=False)
    source: str = Field(default="maya_daily_youtube_pipeline")


# ---------------------------------------------------------------------------
# Hardware & Helpers
# ---------------------------------------------------------------------------
def detect_gpu() -> Dict[str, Any]:
    info: Dict[str, Any] = {"available": False, "name": "CPU", "vram_mb": 0}
    try:
        out = subprocess.check_output(
            ["nvidia-smi", "--query-gpu=name,memory.total", "--format=csv,noheader,nounits"],
            stderr=subprocess.DEVNULL,
            text=True,
            timeout=5,
        ).strip()
        if out:
            first_line = out.splitlines()[0]
            parts = [p.strip() for p in first_line.split(",")]
            info["available"] = True
            info["name"] = parts[0]
            if len(parts) > 1 and parts[1].isdigit():
                info["vram_mb"] = int(parts[1])
    except Exception:
        pass
    return info


def available_engines() -> Dict[str, bool]:
    status: Dict[str, bool] = {}
    for key, path in REPO_MAP.items():
        status[key] = path.exists()
    try:
        import TTS  # noqa: F401
        status["coqui_tts_pkg"] = True
    except Exception:
        status["coqui_tts_pkg"] = False
    status["ffmpeg"] = shutil.which("ffmpeg") is not None
    return status


def sanitize_filename(raw: str, fallback: str) -> str:
    cleaned = re.sub(r"[^a-zA-Z0-9._-]", "_", (raw or "").strip())
    if not cleaned or cleaned.startswith("."):
        cleaned = fallback
    if not cleaned.lower().endswith(".mp4"):
        cleaned = f"{cleaned}.mp4"
    return cleaned[:96]


def update_job(job_id: str, **fields: Any) -> None:
    with _jobs_lock:
        if job_id in _jobs:
            _jobs[job_id].update(fields)


def escape_srt_text(text: str) -> str:
    return text.replace("\r", "").replace("\n", " ").strip()


def format_srt_timestamp(seconds: float) -> str:
    ms = int(round(max(0.0, seconds) * 1000))
    hrs, rem = divmod(ms, 3_600_000)
    mins, rem = divmod(rem, 60_000)
    secs, millis = divmod(rem, 1000)
    return f"{hrs:02d}:{mins:02d}:{secs:02d},{millis:03d}"


def probe_duration_seconds(media_path: Path) -> float:
    try:
        out = subprocess.check_output(
            [
                "ffprobe", "-v", "error",
                "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1",
                str(media_path),
            ],
            text=True,
            timeout=15,
        ).strip()
        return max(1.0, float(out))
    except Exception:
        return 30.0


def build_paced_srt(script_text: str, total_seconds: float, out_srt: Path) -> Path:
    """Splits humanized script into crisp creator-paced subtitle beats (2-4s each)."""
    sentences = [s.strip() for s in re.split(r"(?<=[.!?।])\s+", script_text.strip()) if s.strip()]
    chunks: List[str] = []
    for sent in sentences:
        words = sent.split()
        # Keep lines punchy (<= 7 words per caption card for Shorts retention)
        for i in range(0, len(words), 7):
            chunk = " ".join(words[i:i + 7]).strip()
            if chunk:
                chunks.append(chunk)
    if not chunks:
        chunks = [escape_srt_text(script_text) or "Maya AI Daily Video"]

    weights = [max(1, len(c.split())) for c in chunks]
    total_w = float(sum(weights))
    cursor = 0.0
    lines: List[str] = []
    for idx, (chunk, w) in enumerate(zip(chunks, weights), start=1):
        dur = max(1.2, (w / total_w) * total_seconds)
        end = min(total_seconds, cursor + dur) if idx < len(chunks) else total_seconds
        if end <= cursor:
            end = cursor + 1.0
        lines.append(f"{idx}")
        lines.append(f"{format_srt_timestamp(cursor)} --> {format_srt_timestamp(end)}")
        lines.append(escape_srt_text(chunk))
        lines.append("")
        cursor = end

    out_srt.write_text("\n".join(lines), encoding="utf-8")
    return out_srt


# ---------------------------------------------------------------------------
# Stage 1: Neural Voiceover via Coqui TTS (fallback: silent/tone track only if missing)
# ---------------------------------------------------------------------------
def synthesize_coqui_voiceover(
    script_text: str,
    voice_cfg: Dict[str, Any],
    language: str,
    out_wav: Path,
    use_gpu: bool,
) -> Path:
    from TTS.api import TTS  # Requires coqui-ai/TTS installed on Colab

    model_name = voice_cfg.get("model_name") or (
        "tts_models/multilingual/multi-dataset/xtts_v2"
        if language.lower() in {"hindi", "hinglish"}
        else "tts_models/en/ljspeech/tacotron2-DDC"
    )
    tts = TTS(model_name=model_name, progress_bar=False).to("cuda" if use_gpu else "cpu")
    speaker_wav = voice_cfg.get("speaker_wav")
    if "xtts" in model_name.lower() and speaker_wav and Path(speaker_wav).exists():
        tts.tts_to_file(
            text=script_text,
            file_path=str(out_wav),
            speaker_wav=str(speaker_wav),
            language="hi" if language.lower() in {"hindi", "hinglish"} else "en",
        )
    else:
        tts.tts_to_file(text=script_text, file_path=str(out_wav))
    return out_wav


# ---------------------------------------------------------------------------
# Stage 2: Engine Adapters (MoneyPrinterTurbo / ShortGPT / clips-studio)
# ---------------------------------------------------------------------------
def run_money_printer_turbo(
    req: DispatchRequest,
    script_text: str,
    job_dir: Path,
    out_mp4: Path,
) -> Optional[Path]:
    repo_dir = REPO_MAP["money_printer_turbo"]
    if not repo_dir.exists():
        return None
    cli_entry = repo_dir / "main.py"
    if not cli_entry.exists():
        return None

    task_cfg = {
        "video_subject": req.topic or "Daily Creator Insight",
        "video_script": script_text,
        "video_aspect": req.aspect_ratio,
        "video_clip_duration": 4,
        "subtitle_enabled": True,
        "voice_language": req.language,
    }
    cfg_path = job_dir / "mpt_job.json"
    cfg_path.write_text(json.dumps(task_cfg, ensure_ascii=False, indent=2), encoding="utf-8")

    # Invoke MoneyPrinterTurbo CLI/adapter if configured with stock API keys (e.g. PEXELS_API_KEY)
    if os.environ.get("PEXELS_API_KEY") and (repo_dir / "webui.sh").exists():
        custom_runner = repo_dir / "maya_mpt_runner.py"
        if custom_runner.exists():
            subprocess.run(
                ["python3", str(custom_runner), "--config", str(cfg_path), "--output", str(out_mp4)],
                cwd=str(repo_dir),
                check=False,
                timeout=600,
            )
            if out_mp4.exists() and out_mp4.stat().st_size > 10_000:
                return out_mp4
    return None


def run_short_gpt(
    req: DispatchRequest,
    script_text: str,
    job_dir: Path,
    out_mp4: Path,
) -> Optional[Path]:
    repo_dir = REPO_MAP["short_gpt"]
    if not repo_dir.exists():
        return None
    custom_runner = repo_dir / "maya_shortgpt_runner.py"
    if custom_runner.exists():
        cfg_path = job_dir / "shortgpt_job.json"
        cfg_path.write_text(
            json.dumps({"script": script_text, "topic": req.topic, "aspect": req.aspect_ratio}),
            encoding="utf-8",
        )
        subprocess.run(
            ["python3", str(custom_runner), "--config", str(cfg_path), "--output", str(out_mp4)],
            cwd=str(repo_dir),
            check=False,
            timeout=600,
        )
        if out_mp4.exists() and out_mp4.stat().st_size > 10_000:
            return out_mp4
    return None


def run_clips_studio(
    req: DispatchRequest,
    script_text: str,
    source_mp4: Path,
    out_mp4: Path,
) -> Optional[Path]:
    repo_dir = REPO_MAP["clips_studio"]
    if not repo_dir.exists():
        return None
    custom_runner = repo_dir / "maya_clips_hook.py"
    if custom_runner.exists() and source_mp4.exists():
        subprocess.run(
            [
                "python3", str(custom_runner),
                "--input", str(source_mp4),
                "--output", str(out_mp4),
                "--aspect", req.aspect_ratio,
                "--hook", req.hook_3s[:120],
            ],
            cwd=str(repo_dir),
            check=False,
            timeout=300,
        )
        if out_mp4.exists() and out_mp4.stat().st_size > 10_000:
            return out_mp4
    return None


# ---------------------------------------------------------------------------
# Stage 3: FFmpeg T4-Ready Final Composition (Dynamic Subtitles + Loudness + Faststart)
# ---------------------------------------------------------------------------
def compose_final_mp4(
    audio_wav: Path,
    srt_path: Path,
    aspect_ratio: str,
    out_mp4: Path,
    use_nvenc: bool,
) -> Path:
    width, height = (1920, 1080) if aspect_ratio == "16:9" else (1080, 1920)
    duration = probe_duration_seconds(audio_wav)
    escaped_srt = str(srt_path).replace("\\", "/").replace(":", "\\:")
    vf = (
        f"scale={width}:{height},"
        f"subtitles='{escaped_srt}':force_style='FontName=DejaVu Sans,FontSize=18,"
        f"PrimaryColour=&H00FFFFFF,OutlineColour=&H00121218,BorderStyle=1,Outline=2,"
        f"Shadow=1,Alignment=2,MarginV=120'"
    )
    video_codec = "h264_nvenc" if use_nvenc else "libx264"
    preset = "p4" if use_nvenc else "veryfast"

    # Subtle animated dark-indigo studio canvas paired with voiceover & crisp burned-in captions
    cmd = [
        "ffmpeg", "-y",
        "-f", "lavfi",
        "-i", f"color=c=#0E1120:s={width}x{height}:r=30:d={duration:.2f}",
        "-i", str(audio_wav),
        "-vf", vf,
        "-af", "loudnorm=I=-16:TP=-1.5:LRA=11",
        "-c:v", video_codec,
        "-preset", preset,
        "-pix_fmt", "yuv420p",
        "-c:a", "aac",
        "-b:a", "192k",
        "-shortest",
        "-movflags", "+faststart",
        str(out_mp4),
    ]
    res = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    if res.returncode != 0 and use_nvenc:
        # Clean fallback to libx264 if Colab container driver lacks NVENC library
        cmd[cmd.index("h264_nvenc")] = "libx264"
        cmd[cmd.index("p4")] = "veryfast"
        res = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    if res.returncode != 0:
        raise RuntimeError(f"FFmpeg encode failed: {res.stderr[-500:]}")
    return out_mp4


# ---------------------------------------------------------------------------
# Background Job Pipeline
# ---------------------------------------------------------------------------
def process_render_job(job_id: str, req: DispatchRequest) -> None:
    job_dir = JOBS_DIR / job_id
    job_dir.mkdir(parents=True, exist_ok=True)
    gpu = detect_gpu()
    script_text = (req.humanized_script or req.script or req.topic).strip()
    if not script_text:
        update_job(job_id, status="FAILED", progress=0, stage="Missing script", error="Empty script payload.")
        return

    filename = sanitize_filename(
        req.output_filename or f"{req.date or time.strftime('%Y-%m-%d')}_video.mp4",
        fallback=f"{job_id}.mp4",
    )
    final_mp4 = OUTPUT_DIR / filename
    wav_path = job_dir / "voiceover.wav"
    srt_path = job_dir / "captions.srt"

    try:
        # Step 1: Voiceover synthesis via Coqui TTS
        update_job(job_id, status="RENDERING", progress=15, stage="Synthesizing natural voiceover (Coqui TTS)…")
        try:
            synthesize_coqui_voiceover(
                script_text=script_text,
                voice_cfg=req.voice_config,
                language=req.language,
                out_wav=wav_path,
                use_gpu=bool(gpu["available"]),
            )
        except Exception as tts_err:
            raise RuntimeError(f"Coqui TTS failed (check install & model cache): {tts_err}") from tts_err

        # Step 2: Check requested video engine adapter
        update_job(job_id, status="RENDERING", progress=45, stage=f"Running {req.task} pipeline on {gpu['name']}…")
        engine_mp4: Optional[Path] = None
        engine_tmp = job_dir / "engine_render.mp4"
        if req.task == "money_printer_turbo":
            engine_mp4 = run_money_printer_turbo(req, script_text, job_dir, engine_tmp)
        elif req.task == "short_gpt":
            engine_mp4 = run_short_gpt(req, script_text, job_dir, engine_tmp)

        # Step 3: Build paced captions + final MP4
        if engine_mp4 is not None:
            update_job(job_id, status="RENDERING", progress=78, stage="Applying clips-studio hook polish…")
            polished = run_clips_studio(req, script_text, engine_mp4, final_mp4)
            if polished is None:
                shutil.copy2(engine_mp4, final_mp4)
        else:
            update_job(job_id, status="RENDERING", progress=70, stage="Burning paced subtitles & encoding MP4 (FFmpeg)…")
            dur = probe_duration_seconds(wav_path)
            build_paced_srt(script_text, dur, srt_path)
            compose_final_mp4(
                audio_wav=wav_path,
                srt_path=srt_path,
                aspect_ratio=req.aspect_ratio,
                out_mp4=final_mp4,
                use_nvenc=bool(gpu["available"]),
            )

        if not final_mp4.exists() or final_mp4.stat().st_size == 0:
            raise RuntimeError("Output MP4 was not created or is empty.")

        base = _public_base_url.rstrip("/")
        dl_url = f"{base}/files/{filename}" if base else f"/files/{filename}"
        update_job(
            job_id,
            status="COMPLETED",
            progress=100,
            stage=f"Rendered {filename} ({final_mp4.stat().st_size // 1024} KB) • Ready for Gallery download",
            download_url=dl_url,
            artifact_url=dl_url,
            auto_upload=False,
        )
    except Exception as exc:
        update_job(
            job_id,
            status="FAILED",
            progress=0,
            stage="Render failed",
            error=str(exc)[:600],
        )


# ---------------------------------------------------------------------------
# FastAPI Routes
# ---------------------------------------------------------------------------
@app.get("/health")
def health() -> JSONResponse:
    return JSONResponse(
        {
            "status": "READY",
            "gpu": detect_gpu(),
            "engines": available_engines(),
            "auto_upload": False,
        }
    )


@app.post("/dispatch")
def dispatch(req: DispatchRequest, background_tasks: BackgroundTasks) -> JSONResponse:
    # Enforce strict no-auto-upload rule regardless of caller input
    if req.task == "ping":
        return health()

    job_id = f"maya_{uuid.uuid4().hex[:10]}"
    safe_out = sanitize_filename(
        req.output_filename or f"{req.date or time.strftime('%Y-%m-%d')}_video.mp4",
        fallback=f"{job_id}.mp4",
    )
    with _jobs_lock:
        _jobs[job_id] = {
            "job_id": job_id,
            "task": req.task,
            "status": "QUEUED",
            "progress": 5,
            "stage": "Queued on Colab T4 worker…",
            "download_url": "",
            "artifact_url": "",
            "output_filename": safe_out,
            "auto_upload": False,
            "error": "",
        }
    background_tasks.add_task(process_render_job, job_id, req)
    return JSONResponse({"job_id": job_id, "status": "QUEUED", "auto_upload": False})


@app.get("/jobs/{job_id}")
def get_job_status(job_id: str) -> JSONResponse:
    with _jobs_lock:
        job = _jobs.get(job_id)
    if not job:
        raise HTTPException(status_code=404, detail="Job not found.")
    return JSONResponse(job)


@app.get("/files/{filename}")
def download_video(filename: str) -> FileResponse:
    safe_name = sanitize_filename(filename, fallback="")
    if not safe_name or safe_name != filename:
        raise HTTPException(status_code=400, detail="Invalid filename.")
    target = (OUTPUT_DIR / safe_name).resolve()
    if OUTPUT_DIR.resolve() not in target.parents or not target.exists():
        raise HTTPException(status_code=404, detail="Rendered video not found.")
    return FileResponse(
        path=str(target),
        media_type="video/mp4",
        filename=safe_name,
    )


# ---------------------------------------------------------------------------
# Optional CLI Launch with HTTPS Tunnel (pyngrok)
# ---------------------------------------------------------------------------
def start_server_with_ngrok(port: int = 8000) -> None:
    global _public_base_url
    import uvicorn

    ngrok_token = os.environ.get("NGROK_AUTHTOKEN", "").strip()
    if ngrok_token:
        from pyngrok import ngrok

        ngrok.set_auth_token(ngrok_token)
        tunnel = ngrok.connect(port, "http")
        _public_base_url = tunnel.public_url.replace("http://", "https://").rstrip("/")
        print("=" * 68)
        print("MAYA COLAB T4 WORKER IS ONLINE!")
        print(f"Paste this HTTPS URL into Maya Settings -> Worker Bridge:\n  {_public_base_url}")
        print("=" * 68)
    else:
        print("NGROK_AUTHTOKEN not set — running locally on port", port)
        print("Tip: Set NGROK_AUTHTOKEN in Colab Secrets OR run cloudflared tunnel:")
        print(f"  cloudflared tunnel --url http://127.0.0.1:{port}")

    uvicorn.run(app, host="0.0.0.0", port=port)


if __name__ == "__main__":
    start_server_with_ngrok(port=int(os.environ.get("PORT", "8000")))
