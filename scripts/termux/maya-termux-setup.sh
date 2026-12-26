#!/data/data/com.termux/files/usr/bin/bash
# Maya AI - one-shot official Termux package setup.
# Run in Termux (or let Maya run `termux setup` through the RUN_COMMAND bridge).
set -euo pipefail

echo "== Maya AI Termux setup =="
pkg update -y
pkg install -y python nodejs-lts git gh ffmpeg openssh termux-api

echo "== Versions =="
python --version || true
node --version || true
git --version || true
ffmpeg -version | head -n 1 || true
gh --version | head -n 1 || true

mkdir -p "$HOME/maya-projects"
echo "MAYA_TERMUX_READY"
echo "Projects folder: $HOME/maya-projects"
