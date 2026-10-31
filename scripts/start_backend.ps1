$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root
$Python = Join-Path $Root ".venv\Scripts\python.exe"
if (-not (Test-Path $Python)) {
    py -3 -m venv (Join-Path $Root ".venv")
}
& $Python -m pip install -r requirements.txt
& $Python -m uvicorn backend.main:app --host 127.0.0.1 --port 8765
