
$dockerDir = Join-Path $PSScriptRoot "..\..\docker"
$composeFile = Join-Path $dockerDir "docker-compose.yml"

# Ask for reset
$choice = Read-Host "Type RESET to wipe databases, or press Enter to start"

if ($choice -eq "RESET") {
    Write-Host "`n Wiping Databases..." -ForegroundColor Cyan
    docker compose -f $composeFile down -v
}

Write-Host "`nInitializing Databases..." -ForegroundColor Green
docker compose -f $composeFile up -d

Write-Host "`nFollowing Containers are running:" -ForegroundColor Cyan
docker ps --filter "name=postgres-server" --format "table {{.Names}}\t{{.Status}}\t{{.Ports}}"

Write-Host "`n Databases are ready." -ForegroundColor Green


Read-Host "Press Enter"
$cliScript = Join-Path $PSScriptRoot "cli-UI.ps1"
if (Test-Path $cliScript) {
    & $cliScript
} else {
    Write-Host "CLI script not found at: $cliScript" -ForegroundColor Red
    Write-Host ""
    Write-Host "Expected location: .\scripts\load-balancer-cli-advanced.ps1" -ForegroundColor Yellow
    Write-Host ""
    Read-Host "Press Enter to exit"
}