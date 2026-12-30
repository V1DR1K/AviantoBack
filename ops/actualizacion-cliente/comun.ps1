# Funciones compartidas por actualizar, volver-atras, arrancar y diagnostico.
$ErrorActionPreference = 'Continue'
$TareaArranque = 'Avianto - arranque automatico'

function Leer-Env($carpeta) {
  $mapa = @{}
  Get-Content (Join-Path $carpeta '.env') -Encoding UTF8 | ForEach-Object { if ($_ -match "^([A-Z_]+)='?(.*?)'?$") { $mapa[$Matches[1]] = $Matches[2] } }
  return $mapa
}

function Carpeta-Tarea {
  $t = Get-ScheduledTask -TaskName $TareaArranque -ErrorAction SilentlyContinue
  if ($t -and @($t.Actions)[0].Arguments -match '-File\s+"?([^"]+?)[\\/]arrancar\.ps1') { return $Matches[1].TrimEnd('\', '/') }
  return $null
}

function Carpeta-Contenedor($proyecto) {
  $id = docker ps -a -q --filter "label=com.docker.compose.project=$proyecto" --filter 'label=com.docker.compose.service=app' | Select-Object -First 1
  if (-not $id) { return $null }
  $dato = docker inspect $id | Out-String | ConvertFrom-Json
  return @($dato)[0].Config.Labels.'com.docker.compose.project.working_dir'
}

function Esperar-Sano($servicio, $segundos = 300) {
  for ($i = 0; $i -lt $segundos; $i += 2) {
    $id = docker compose ps -q $servicio
    if ($id -and (docker inspect -f '{{.State.Health.Status}}' $id) -eq 'healthy') { return $true }
    Start-Sleep -Seconds 2
  }
  return $false
}

# SQL por la conexión interna de Postgres (no pide clave). Devuelve las filas como texto.
function Sql($base, $consulta) {
  $u = (Leer-Env (Get-Location).Path)['POSTGRES_USER']; if (-not $u) { $u = 'avianto' }
  $salida = $consulta | docker compose exec -T postgres psql -U $u -d $base -q -At -v ON_ERROR_STOP=1
  if ($LASTEXITCODE -ne 0) { return $null }
  return ($salida -join "`n").Trim()
}

function Datos-Conexion {
  $c = docker compose config --format json | Out-String | ConvertFrom-Json
  $a = $c.services.app.environment
  return @{ Usuario = $a.POSTGRES_USER; Clave = $a.POSTGRES_PASSWORD; Base = ($a.DATABASE_URL -split '/')[-1] }
}

# Prueba la clave por la red interna, igual que la usa el sistema.
function Clave-Funciona($d) {
  docker compose exec -T -e "PGPASSWORD=$($d.Clave)" postgres psql -h postgres -U $d.Usuario -d $d.Base -w -Atc 'select 1' *> $null
  return ($LASTEXITCODE -eq 0)
}

# Si la clave de .env no es la que guarda la base, la base se ajusta a .env. No toca datos.
function Reparar-Clave($d) {
  if (Clave-Funciona $d) { return 'ok' }
  if ($d.Clave -match '[^\x21-\x7E]' -or $d.Clave.Contains('"')) { return 'error' }
  'ALTER ROLE :"usuario" WITH PASSWORD :''clave'';' | docker compose exec -T postgres psql -U $d.Usuario -d $d.Base -q -v ON_ERROR_STOP=1 -v "usuario=$($d.Usuario)" -v "clave=$($d.Clave)"
  if (Clave-Funciona $d) { return 'reparada' }
  return 'error'
}

function Ip-Local {
  $c = Get-NetIPConfiguration -ErrorAction SilentlyContinue | Where-Object { $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' } | Select-Object -First 1
  if ($c) { return @($c.IPv4Address)[0].IPAddress }
  return $null
}

# Código HTTP de un login vacío mandado como lo manda el navegador: 400 = bien, 403 = bloqueo de origen (CORS).
function Probar-Login($direccion) {
  try {
    $r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$direccion/api/auth/login" -Headers @{ Origin = $direccion } -ContentType 'application/json' -Body '{}' -TimeoutSec 10
    return [int]$r.StatusCode
  } catch { if ($_.Exception.Response) { return [int]$_.Exception.Response.StatusCode } return 0 }
}
