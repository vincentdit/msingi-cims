# Review R-14 (b409): deploy CIMS from the PC in one command, from the repository folder:
#     powershell -ExecutionPolicy Bypass -File .\deploy\scripts\deploy.ps1
#     ... deploy.ps1 -SkipCiCheck    emergency only: deploys without waiting for GitHub's CI (logged on the server)
#     ... deploy.ps1 -AllowOlder     deploys a commit older than main on purpose (going back to a known good release)
#     ... deploy.ps1 -SkipRehearsal  emergency only: migrates without trying the migrations on a copy first (b417; logged)
# It refuses uncommitted or unpushed work, packs HEAD with git archive (no secrets: deploy/.env and keys are not in git),
# copies it to the server and runs deploy/scripts/deploy.sh there, which checks GitHub's CI for that exact commit first.
param(
    [switch]$SkipCiCheck,
    [switch]$AllowOlder,
    [switch]$SkipRehearsal,
    [string]$Server = "root@178.104.240.146"
)
$ErrorActionPreference = "Continue"   # git and scp write progress to stderr; each step checks its exit code
Set-Location (git rev-parse --show-toplevel)

$dirty = git status --porcelain --untracked-files=no
if ($dirty) { Write-Host "STOP: there are changes not committed yet:"; $dirty; exit 1 }
git fetch -q origin main
$local = git rev-parse HEAD
$remote = git rev-parse origin/main
if (($local -ne $remote) -and -not $AllowOlder) { Write-Host "STOP: this commit is not the one on GitHub's main - push first (git push origin main) or pull"; exit 1 }

$pkg = Join-Path $env:TEMP "cims-update.tar.gz"
git archive --format=tar.gz -o $pkg HEAD backend frontend deploy
Write-Host "package: $($local.Substring(0,7)), $([math]::Round((Get-Item $pkg).Length / 1MB, 1)) MB"
scp $pkg "${Server}:/root/cims-update.tar.gz"
if ($LASTEXITCODE -ne 0) { Write-Host "STOP: could not copy the package to the server"; exit 1 }

$envs = ""
if ($SkipCiCheck) { $envs += "CIMS_SKIP_CI_CHECK=1 " }
if ($AllowOlder) { $envs += "CIMS_ALLOW_OLDER=1 " }
if ($SkipRehearsal) { $envs += "CIMS_SKIP_REHEARSAL=1 " }
Get-Content deploy/scripts/deploy.sh -Raw | ssh $Server "tr -d '\r' | ${envs}bash -s"
exit $LASTEXITCODE
