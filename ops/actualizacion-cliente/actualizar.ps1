# Actualiza Avianto conservando la base, las fotos y el archivo .env. No borra volúmenes ni datos.
# -Carpeta: carpeta instalada (normalmente C:\Avianto).  -Proyecto: nombre del proyecto compose (para ensayos).
param([string]$Carpeta, [string]$Proyecto = 'avianto', [switch]$SinPausa)
$paquete = $PSScriptRoot
. (Join-Path $paquete 'comun.ps1')
$env:COMPOSE_PROJECT_NAME = $Proyecto
$sello = Get-Date -Format 'yyyyMMdd-HHmmss'

function Fin($codigo) { if (-not $SinPausa) { Read-Host 'Enter para cerrar' }; exit $codigo }
function Parar($mensaje) {
  Write-Host "`nNO SE PUDO ACTUALIZAR: $mensaje" -ForegroundColor Red
  Write-Host 'No borres nada. Sacá una foto de esta ventana.' -ForegroundColor Yellow
  Fin 1
}

docker info *> $null
if ($LASTEXITCODE -ne 0) { Parar "Docker Desktop no está abierto. Abrilo y esperá a 'Engine running'." }

# 1. Carpeta instalada: si el arranque automático y el contenedor apuntan a carpetas distintas, hay que elegir.
$deContenedor = Carpeta-Contenedor $Proyecto
$deTarea = if ($Proyecto -eq 'avianto') { Carpeta-Tarea } else { $null }
if (-not $Carpeta) {
  $distintas = @(@($deContenedor, $deTarea) | Where-Object { $_ } | ForEach-Object { $_.TrimEnd('\', '/').ToLower() } | Select-Object -Unique)
  if ($distintas.Count -gt 1) { Parar "Hay dos carpetas de Avianto: contenedor = $deContenedor ; arranque automático = $deTarea. Ejecutá: .\actualizar.ps1 -Carpeta C:\Avianto (la que sea la correcta)." }
  $Carpeta = if ($deContenedor) { $deContenedor } else { $deTarea }
}
if (-not $Carpeta -or -not (Test-Path (Join-Path $Carpeta '.env')) -or -not (Test-Path (Join-Path $Carpeta 'docker-compose.yml'))) { Parar "No encontré la instalación (.env y docker-compose.yml) en '$Carpeta'." }
foreach ($otra in @($deContenedor, $deTarea)) {
  if ($otra -and $otra.TrimEnd('\', '/') -ne $Carpeta.TrimEnd('\', '/')) { Write-Host "AVISO: también aparece la carpeta $otra. Se usa $Carpeta." -ForegroundColor Yellow }
}
Set-Location $Carpeta
Write-Host "Avianto instalado en: $Carpeta"
$envMap = Leer-Env $Carpeta
if ($envMap['AVIANTO_VERSION'] -and $envMap['AVIANTO_VERSION'] -ne 'latest') { Parar 'El .env fija AVIANTO_VERSION: quitá esa línea.' }
docker volume inspect "${Proyecto}_postgres_data" *> $null
if ($LASTEXITCODE -ne 0) { Parar "No existe el volumen ${Proyecto}_postgres_data. No sigo: se crearía una base vacía." }

$tars = @(Get-ChildItem (Join-Path $paquete 'imagenes') -Filter *.tar -ErrorAction SilentlyContinue)
if ($tars.Count -eq 0) { Parar 'Faltan las imágenes (.tar) en la carpeta imagenes.' }
foreach ($t in $tars) {
  if (-not (Test-Path "$($t.FullName).sha256")) { Parar "Falta $($t.Name).sha256" }
  if ((Get-FileHash $t.FullName -Algorithm SHA256).Hash -ne ((Get-Content "$($t.FullName).sha256" -Raw).Trim() -split '\s+')[0]) { Parar "$($t.Name) llegó dañado. Copialo de nuevo." }
}

# 2. Base arriba y clave correcta.
Write-Host "`n[1/5] Revisando la base de datos..."
docker compose up -d --no-recreate postgres
if ($LASTEXITCODE -ne 0 -or -not (Esperar-Sano 'postgres')) { Parar 'La base de datos no arrancó.' }
$d = Datos-Conexion
if (-not $d.Usuario -or -not $d.Clave -or -not $d.Base) { Parar 'No pude leer los datos de conexión.' }
$clave = Reparar-Clave $d
if ($clave -eq 'error') { Parar 'La clave de .env no coincide con la de la base y no pude corregirla.' }
if ($clave -eq 'reparada') { Write-Host '      La clave de .env no coincidía con la de la base: corregida.' -ForegroundColor Yellow }
$versionAntes = Sql $d.Base 'select max(version::int) from flyway_schema_history where success'
if (-not $versionAntes) { Parar 'No pude leer la versión de la base.' }
if ([int]$versionAntes -lt 9) { Parar "Base demasiado vieja (versión $versionAntes): actualizarla borraría datos." }

# 3. Guardar lo actual (imágenes y configuración) y cargar lo nuevo.
Write-Host "`n[2/5] Guardando la versión actual y cargando la nueva..."
$actuales = @{}
foreach ($s in 'app', 'frontend') {
  $id = docker compose ps -a -q $s
  if (-not $id) { Parar "No encontré el contenedor $s." }
  $actuales[$s] = docker inspect -f '{{.Image}}' $id
}
docker tag $actuales['app'] "avianto/back:anterior-$sello"; if ($LASTEXITCODE -ne 0) { Parar 'No pude guardar la imagen actual.' }
docker tag $actuales['frontend'] "avianto/front:anterior-$sello"; if ($LASTEXITCODE -ne 0) { Parar 'No pude guardar la imagen actual.' }
# Mientras no se llegue al paso 4, "latest" tiene que seguir siendo la versión actual: si no, al reiniciar
# la PC se instalaría sola la nueva, sin copia ni control.
function Restaurar-Latest {
  docker tag "avianto/back:anterior-$sello" avianto/back:latest
  docker tag "avianto/front:anterior-$sello" avianto/front:latest
}
$nuevas = @{}
foreach ($t in $tars) {
  $salida = docker load -i $t.FullName
  $cargo = $LASTEXITCODE -eq 0
  foreach ($linea in $salida) {
    if ($linea -match '^Loaded image(?: ID)?:\s*(\S+)') {
      $idNuevo = docker image inspect -f '{{.Id}}' $Matches[1]
      if ($t.Name -match 'back') { $nuevas['back'] = $idNuevo } elseif ($t.Name -match 'front') { $nuevas['front'] = $idNuevo }
    }
  }
  Restaurar-Latest
  if (-not $cargo) { Parar "No pude cargar $($t.Name)." }
}
if (-not $nuevas['back'] -or -not $nuevas['front']) { Parar 'Los .tar tienen que llamarse con back y front, y traer una imagen cada uno.' }

# 4. Sistema detenido: copia verificada y copia interna de la base para poder volver atrás.
Write-Host "`n[3/5] Deteniendo Avianto y haciendo las copias de seguridad..."
docker compose stop proxy frontend app
$carpetaCopias = $envMap['AVIANTO_BACKUP_DIR']
if (-not $carpetaCopias -or -not (Test-Path $carpetaCopias)) { $carpetaCopias = Join-Path $Carpeta 'copias'; New-Item -ItemType Directory -Force $carpetaCopias | Out-Null }
$copia = Join-Path $carpetaCopias "avianto-antes-de-actualizar-$sello.dump"
function Parar-Y-Arrancar($mensaje) { docker compose start app frontend proxy; Parar "$mensaje Avianto quedó como estaba." }

docker compose exec -T postgres pg_dump -U $d.Usuario -d $d.Base -Fc -f /tmp/antes.dump
if ($LASTEXITCODE -ne 0) { Parar-Y-Arrancar 'Falló la copia de seguridad.' }
docker compose cp postgres:/tmp/antes.dump $copia
if ($LASTEXITCODE -ne 0 -or -not (Test-Path $copia) -or (Get-Item $copia).Length -lt 1000) { Parar-Y-Arrancar 'No pude guardar la copia en disco.' }

# Verificación real: se restaura en una base aparte y se comparan las filas de cada tabla.
$contar = "select string_agg(table_name || '=' || (xpath('/row/c/text()', query_to_xml(format('select count(*) as c from public.%I', table_name), false, true, '')))[1]::text, ',' order by table_name) from information_schema.tables where table_schema='public' and table_type='BASE TABLE'"
$prueba = "avianto_verificacion_$($sello -replace '-', '_')"
if ($null -eq (Sql 'postgres' "create database $prueba")) { Parar-Y-Arrancar 'No pude crear la base de verificación.' }
docker compose exec -T postgres pg_restore -U $d.Usuario -d $prueba --no-owner --exit-on-error --section=pre-data --section=data /tmp/antes.dump
$restauro = $LASTEXITCODE -eq 0
# Índices y restricciones aparte: hay un problema conocido con duplicados en categorías y controles de revisión.
docker compose exec -T postgres pg_restore -U $d.Usuario -d $prueba --no-owner --section=post-data /tmp/antes.dump *> (Join-Path $paquete "indices-$sello.log")
if ($LASTEXITCODE -ne 0) { Write-Host "AVISO: la copia tiene todos los datos, pero algún índice no se pudo recrear (ver indices-$sello.log)." -ForegroundColor Yellow }
$filasReal = Sql $d.Base $contar
$filasCopia = Sql $prueba $contar
Sql 'postgres' "drop database $prueba" | Out-Null   # solo la base temporal creada arriba
docker compose exec -T postgres rm -f /tmp/antes.dump
if (-not $restauro -or -not $filasReal -or $filasReal -cne $filasCopia) { Parar-Y-Arrancar 'La copia de seguridad no se pudo verificar.' }
Write-Host "      Copia verificada: $copia" -ForegroundColor Green
$baseAnterior = "avianto_antes_$($sello -replace '-', '_')"
if ($null -eq (Sql 'postgres' "create database $baseAnterior template $($d.Base)")) { Parar-Y-Arrancar 'No pude crear la copia interna de la base.' }

# 5. Cambiar versión.
Write-Host "`n[4/5] Instalando la versión nueva..."
docker tag $nuevas['back'] avianto/back:latest
docker tag $nuevas['front'] avianto/front:latest
foreach ($archivo in 'nginx.conf', 'arrancar.ps1', 'comun.ps1') {
  $destino = Join-Path $Carpeta $archivo
  if (Test-Path $destino) { Copy-Item $destino "$destino.anterior-$sello" }
}
foreach ($archivo in 'nginx.conf', 'arrancar.ps1', 'comun.ps1', 'volver-atras.ps1', 'diagnostico.ps1') { Copy-Item (Join-Path $paquete $archivo) $Carpeta -Force }
@{ Sello = $sello; Proyecto = $Proyecto; Base = $d.Base; BaseAnterior = $baseAnterior; VersionAntes = $versionAntes; Copia = $copia } |
  ConvertTo-Json | Set-Content (Join-Path $Carpeta 'actualizacion-estado.json') -Encoding UTF8

docker compose up -d --no-deps --no-build --force-recreate app
$ok = ($LASTEXITCODE -eq 0) -and (Esperar-Sano 'app')
if ($ok) { docker compose up -d --no-deps --no-build --force-recreate frontend; $ok = ($LASTEXITCODE -eq 0) -and (Esperar-Sano 'frontend') }
if ($ok) { docker compose up -d --no-deps --no-build --force-recreate proxy; $ok = $LASTEXITCODE -eq 0 }

$puerto = if ($envMap['AVIANTO_PORT']) { $envMap['AVIANTO_PORT'] } else { '8080' }
if ($ok) {
  $ok = $false
  for ($i = 0; $i -lt 30 -and -not $ok; $i++) { Start-Sleep 2; $ok = (Probar-Login "http://localhost:$puerto") -eq 400 }
}
if (-not $ok) {
  docker compose logs --tail 200 app frontend proxy *> (Join-Path $paquete "error-$sello.log")
  Write-Host 'La versión nueva no arrancó: vuelvo a la anterior.' -ForegroundColor Yellow
  & (Join-Path $Carpeta 'volver-atras.ps1') -Carpeta $Carpeta -SinPreguntar -SinPausa
  if ($LASTEXITCODE -ne 0) { Parar "Falló la actualización y TAMBIÉN la vuelta atrás. NO carguen datos. Copia: $copia" }
  Parar "Falló la actualización (ver error-$sello.log)."
}

Write-Host "`n[5/5] Revisando el acceso desde la red local..."
$ip = Ip-Local
if ($envMap['AVIANTO_BIND'] -ne '0.0.0.0') { Write-Host "AVISO: en .env falta AVIANTO_BIND=0.0.0.0; los celulares no van a poder entrar." -ForegroundColor Yellow }
if ($ip) {
  $codigo = Probar-Login "http://${ip}:$puerto"
  if ($codigo -ne 400) { Write-Host "AVISO: por http://${ip}:$puerto respondió $codigo (se esperaba 400)." -ForegroundColor Yellow }
}
Write-Host "`nLISTO. Base: versión $versionAntes -> $(Sql $d.Base 'select max(version::int) from flyway_schema_history where success')." -ForegroundColor Green
# Solo informa: fichas con trabajos en dólares que ya habían cobrado en pesos más de lo presupuestado en pesos.
$revisar = Sql $d.Base 'select numero from ficha where cobro_en_pesos and deleted_at is null order by numero'
if ($null -eq $revisar) { Write-Host 'AVISO: no pude listar las fichas a revisar (la actualización está bien igual).' -ForegroundColor Yellow }
elseif (-not $revisar) { Write-Host 'No hay fichas para revisar por el cambio de saldos en dólares.' }
else {
  $lista = @($revisar -split "`n")
  $archivoRevisar = Join-Path $paquete "fichas-a-revisar-$sello.txt"
  $lista | Set-Content $archivoRevisar -Encoding UTF8
  Write-Host "REVISAR CON EL CLIENTE: $($lista.Count) ficha(s) siguen con una sola cuenta en pesos: $($lista -join ', ') (guardado en $archivoRevisar)" -ForegroundColor Yellow
}
Write-Host "En esta PC: http://localhost:$puerto   Desde el celular (mismo WiFi): http://${ip}:$puerto"
Fin 0
