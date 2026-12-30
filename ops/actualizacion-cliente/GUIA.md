# Actualizar Avianto en la PC del cliente

Se conservan la base, las fotos y el `.env`. Hacerlo cuando nadie esté usando el sistema.
**No usar** `instalar.bat`, `restaurar.bat`, `docker compose down -v` ni "Clean / Purge data".

## 0. Antes de ir
Las imágenes ya vienen dentro de la carpeta `imagenes`: `avianto-back.tar` y `avianto-front.tar`, cada una con su `.sha256` (`avianto-back.tar.sha256` y `avianto-front.tar.sha256`). Comprobar que estén los cuatro archivos; sin ellos no se puede actualizar.
La PC del cliente **no necesita internet**: llevar la carpeta completa (por ejemplo en un pendrive).

## 1. Preparar
Abrir Docker Desktop y esperar "Engine running". Copiar esta carpeta a `C:\actualizacion-avianto` (fuera de OneDrive).
Abrir PowerShell **como administrador**:

```powershell
Set-ExecutionPolicy -Scope Process Bypass -Force
Set-Location C:\actualizacion-avianto
Get-ChildItem -Recurse | Unblock-File
```

## 2. Diagnóstico (no cambia nada)
```powershell
.\diagnostico.ps1 -Carpeta C:\Avianto
```
Abrir el `.txt` que genera y guardarlo. Si "Carpeta del contenedor" y "Carpeta del arranque auto." son distintas, hay dos instalaciones: ver cuál tiene el `.env` bueno (normalmente `C:\Avianto`).

## 3. Actualizar
```powershell
.\actualizar.ps1 -Carpeta C:\Avianto
```
Hace solo, en este orden: verifica los archivos, corrige la clave de la base si no coincide, guarda las imágenes actuales, detiene el sistema, hace la copia y la prueba restaurándola, instala la versión nueva y comprueba el login. Si la nueva no arranca, vuelve sola a la anterior. Termina en `LISTO`, con la base en la versión 44 o mayor (por ejemplo `versión 38 -> 44`). Si aparece `REVISAR CON EL CLIENTE`, ver "Fichas en dólares".

## 4. Arranque automático
Debe apuntar a `C:\Avianto`:
```powershell
$accion = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument '-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File "C:\Avianto\arrancar.ps1"'
$disparo = New-ScheduledTaskTrigger -AtLogOn
$opciones = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -ExecutionTimeLimit (New-TimeSpan -Hours 1)
Register-ScheduledTask -TaskName 'Avianto - arranque automatico' -Action $accion -Trigger $disparo -Settings $opciones -Force
```

## 5. Acceso desde el celular
En `C:\Avianto\.env` tiene que estar `AVIANTO_BIND=0.0.0.0` (si se cambia: `Set-Location C:\Avianto; docker compose up -d proxy`).

Ver la IP de la PC y el tipo de red:
```powershell
Get-NetIPConfiguration | Where-Object IPv4DefaultGateway | Select-Object InterfaceAlias, @{n='IP';e={$_.IPv4Address.IPAddress}}, @{n='Router';e={$_.IPv4DefaultGateway.NextHop}}
Get-NetConnectionProfile
```
Si la red del taller figura como `Public`:
```powershell
Set-NetConnectionProfile -InterfaceAlias 'Wi-Fi' -NetworkCategory Private
```
(usar el `InterfaceAlias` que mostró el comando anterior).

Abrir el puerto en el firewall (una sola vez):
```powershell
if (-not (Get-NetFirewallRule -DisplayName 'Avianto (acceso desde la red local)' -ErrorAction SilentlyContinue)) { New-NetFirewallRule -DisplayName 'Avianto (acceso desde la red local)' -Direction Inbound -Action Allow -Protocol TCP -LocalPort 8080 -Profile Private,Domain }
```
Para que la PC no se suspenda enchufada:
```powershell
powercfg /change standby-timeout-ac 0
```

**IP fija:** lo más seguro es reservarla en el router (suele llamarse "Reserva DHCP" o "Address reservation"): entrar a la dirección del Router, elegir la PC y asignarle siempre la misma IP. La MAC de la PC se ve con `Get-NetAdapter | Where-Object Status -eq Up | Select-Object Name, MacAddress`.

## 6. Comprobar
**Orígenes permitidos (CORS):**
```powershell
Set-Location C:\Avianto; docker compose exec app printenv CORS_ALLOWED_ORIGINS
```
Lo esperado es `http://localhost:8080` (o lo que diga `AVIANTO_ALLOWED_ORIGINS` en el `.env`); anotarlo. La IP no hace falta agregarla: el `nginx.conf` de este paquete hace que entrar por IP cuente como el mismo sitio. La prueba que manda es la del celular (punto 2): si el login falla ahí y en la PC anda, sacar una foto del error y correr `.\diagnostico.ps1`.

1. En la PC: `http://localhost:8080`, `Ctrl+F5`, ver que estén las fichas.
2. En el celular (mismo WiFi, no el de invitados): `http://IP-DE-LA-PC:8080`, iniciar sesión, abrir una ficha, agregar un trabajo y cancelar sin guardar. Si hay una ficha con trabajos en dólares, abrirla, mirar los dos saldos y generar su PDF.
3. **Reiniciar la PC**, iniciar sesión en Windows, esperar unos 3 minutos y volver a entrar desde el celular. Si falla, correr `.\diagnostico.ps1` y guardar el resultado.

## Fichas en dólares (revisar con el cliente)
Desde esta versión, las fichas con trabajos en dólares llevan **un saldo aparte en dólares**, además del de pesos. Los pagos ya cargados quedan en pesos, tal como se registraron.

Excepción: las fichas que ya habían cobrado en pesos **más de lo presupuestado en pesos** siguen con una sola cuenta. Hay que mirarlas con el cliente después de actualizar.

Al terminar, `actualizar.ps1` muestra sus números y los guarda en `fichas-a-revisar-FECHA.txt`. Si la lista sale vacía, no hay ninguna en ese caso (es lo esperable si la versión anterior todavía no permitía cargar trabajos en dólares).

## Volver atrás
Lo cargado después de actualizar deja de verse (la base nueva no se borra, queda renombrada).
```powershell
Set-Location C:\Avianto
.\volver-atras.ps1
```
La copia en disco `avianto-antes-de-actualizar-FECHA.dump` queda en la carpeta de copias (normalmente `C:\AviantoBackups`).

Si durante la actualización apareció el aviso de índices (`indices-FECHA.log`), la copia en disco tiene los datos, pero para restaurarla a mano primero habría que quitar los duplicados en categorías y controles de revisión. `volver-atras.ps1` no depende de eso.
