# Se ejecuta al iniciar sesión en Windows: espera a Docker y a la base, corrige la clave si no coincide y levanta Avianto.
Set-Location -Path $PSScriptRoot
. (Join-Path $PSScriptRoot 'comun.ps1')
$log = Join-Path $PSScriptRoot 'arranque.log'
function Log($m) { "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')  $m" | Add-Content -Path $log -Encoding UTF8 }
if ((Test-Path $log) -and (Get-Item $log).Length -gt 200KB) { Move-Item $log "$log.1" -Force }

Log "Inicio de sesión: preparando Avianto desde $PSScriptRoot"
$exe = Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe'
$limite = (Get-Date).AddMinutes(8); $abierto = $false
while ((Get-Date) -lt $limite) {
  docker info *> $null
  if ($LASTEXITCODE -eq 0) { break }
  if (-not $abierto -and -not (Get-Process 'Docker Desktop' -ErrorAction SilentlyContinue) -and (Test-Path $exe)) { Start-Process $exe; $abierto = $true }
  Start-Sleep 10
}
docker info *> $null
if ($LASTEXITCODE -ne 0) { Log 'ERROR: Docker no estuvo listo en 8 minutos.'; exit 1 }

docker compose up -d --no-recreate postgres *>> $log
if (-not (Esperar-Sano 'postgres')) { Log 'ERROR: la base no quedó sana.'; exit 1 }
$clave = Reparar-Clave (Datos-Conexion)
Log "Clave de la base: $clave"
if ($clave -eq 'error') { Log 'ERROR: la clave de .env no sirve.'; exit 1 }
docker compose up -d *>> $log
if (-not (Esperar-Sano 'app')) { docker compose logs --tail 60 app *>> $log; docker compose restart app *>> $log }
if (-not (Esperar-Sano 'app') -or -not (Esperar-Sano 'frontend')) { Log 'ERROR: el sistema no quedó sano.'; exit 1 }
# nginx recuerda las direcciones internas del arranque anterior: se reinicia al final.
docker compose restart proxy *>> $log
Log 'Avianto levantado correctamente.'
