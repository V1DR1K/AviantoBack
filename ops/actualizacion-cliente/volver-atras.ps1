# Vuelve a la versión y a la base de antes de la última actualización. No borra nada: la base nueva queda renombrada.
param([string]$Carpeta = $PSScriptRoot, [switch]$SinPreguntar, [switch]$SinPausa)
. (Join-Path $PSScriptRoot 'comun.ps1')
function Fin($codigo) { if (-not $SinPausa) { Read-Host 'Enter para cerrar' }; exit $codigo }
function Parar($m) { Write-Host "ERROR: $m  NO carguen datos y no borren nada." -ForegroundColor Red; Fin 1 }

Set-Location $Carpeta
$archivoEstado = Join-Path $Carpeta 'actualizacion-estado.json'
if (-not (Test-Path $archivoEstado)) { Parar 'No hay ninguna actualización para deshacer.' }
$e = Get-Content $archivoEstado -Raw -Encoding UTF8 | ConvertFrom-Json
$env:COMPOSE_PROJECT_NAME = $e.Proyecto
if (-not $SinPreguntar) {
  Write-Host 'ATENCIÓN: lo cargado DESPUÉS de la actualización deja de verse.' -ForegroundColor Yellow
  if ((Read-Host 'Escribí VOLVER para continuar') -cne 'VOLVER') { Write-Host 'Cancelado.'; Fin 0 }
}
docker compose stop proxy frontend app
docker compose up -d --no-recreate postgres
if (-not (Esperar-Sano 'postgres')) { Parar 'La base no arrancó.' }
if ((Sql 'postgres' "select 1 from pg_database where datname='$($e.BaseAnterior)'") -ne '1') { Parar "No existe la copia $($e.BaseAnterior). La copia en disco está en $($e.Copia)." }
$fallida = "avianto_reemplazada_$((Get-Date -Format 'yyyyMMdd_HHmmss'))"
if ($null -eq (Sql 'postgres' "select pg_terminate_backend(pid) from pg_stat_activity where datname='$($e.Base)' and pid<>pg_backend_pid(); alter database $($e.Base) rename to $fallida;")) { Parar 'No pude apartar la base actual.' }
if ($null -eq (Sql 'postgres' "alter database $($e.BaseAnterior) rename to $($e.Base);")) { Sql 'postgres' "alter database $fallida rename to $($e.Base);" | Out-Null; Parar 'No pude recuperar la base anterior.' }
docker tag "avianto/back:anterior-$($e.Sello)" avianto/back:latest
docker tag "avianto/front:anterior-$($e.Sello)" avianto/front:latest
$nginxViejo = Join-Path $Carpeta "nginx.conf.anterior-$($e.Sello)"
if (Test-Path $nginxViejo) { Copy-Item $nginxViejo (Join-Path $Carpeta 'nginx.conf') -Force }
docker compose up -d --no-build --force-recreate app frontend proxy
if ($LASTEXITCODE -ne 0 -or -not (Esperar-Sano 'app') -or -not (Esperar-Sano 'frontend')) { Parar 'La versión anterior no arrancó.' }
Rename-Item $archivoEstado "actualizacion-estado-deshecha-$($e.Sello).json"
Write-Host "Listo: versión y base anteriores. La base nueva quedó guardada como $fallida." -ForegroundColor Green
Fin 0
