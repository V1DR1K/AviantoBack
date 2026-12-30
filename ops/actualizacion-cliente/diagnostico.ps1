# Solo lee: junta la información para saber por qué no conecta. No muestra claves.
param([string]$Carpeta = 'C:\Avianto', [string]$Proyecto = 'avianto')
. (Join-Path $PSScriptRoot 'comun.ps1')
$env:COMPOSE_PROJECT_NAME = $Proyecto
$salida = Join-Path $PSScriptRoot "diagnostico-$(Get-Date -Format 'yyyyMMdd-HHmmss').txt"
& {
  "Carpeta indicada:            $Carpeta"
  "Carpeta del contenedor:      $(Carpeta-Contenedor $Proyecto)"
  "Carpeta del arranque auto.:  $(Carpeta-Tarea)"
  "IP local:                    $(Ip-Local)"
  "--- Volúmenes"; docker volume ls --filter name=postgres
  "--- Contenedores"; docker ps -a --filter "label=com.docker.compose.project=$Proyecto"
  if (Test-Path (Join-Path $Carpeta '.env')) {
    Set-Location $Carpeta
    "La clave de .env sirve:      $(Clave-Funciona (Datos-Conexion))"
    Leer-Env $Carpeta | ForEach-Object { "AVIANTO_BIND=$($_['AVIANTO_BIND'])  AVIANTO_PORT=$($_['AVIANTO_PORT'])  AVIANTO_BACKUP_DIR=$($_['AVIANTO_BACKUP_DIR'])" }
    "--- arranque.log"; Get-Content arranque.log -Tail 60 -ErrorAction SilentlyContinue
    "--- Log del sistema"; docker compose logs --tail 80 app
  }
  "--- Red"; Get-NetConnectionProfile | Format-Table Name, InterfaceAlias, NetworkCategory
  "--- Firewall"; Get-NetFirewallRule -DisplayName 'Avianto*' -ErrorAction SilentlyContinue | Format-Table DisplayName, Enabled, Profile
} *>&1 | Out-File $salida -Encoding UTF8
Write-Host "Guardado en $salida"
