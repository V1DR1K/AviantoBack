package com.avianto.back;

import static com.avianto.back.ApiDtos.*;
import jakarta.validation.Valid;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.io.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Function;

@RestController @RequestMapping("/api")
public class ApiController {
  // Las fichas eliminadas solo las puede pedir quien tiene permiso para eliminarlas.
  private static final String VER_FICHAS = "hasAuthority('PERM_fichas.ver') and ((!#includeDeleted and (#estado == null or !#estado.trim().equalsIgnoreCase('Eliminadas'))) or hasAuthority('PERM_fichas.eliminar'))";

  private final ApiService api; private final AuthService auth; private final LoginThrottle throttle;
  ApiController(ApiService api,AuthService auth,LoginThrottle throttle){this.api=api;this.auth=auth;this.throttle=throttle;}
  @PostMapping("/auth/login") public SessionResponse login(@Valid @RequestBody LoginRequest r,jakarta.servlet.http.HttpServletRequest request){return throttle.attempt(r.username(),ClientIp.of(request.getRemoteAddr(),request.getHeader("CF-Connecting-IP")),()->auth.login(r));}
  @PostMapping("/auth/refresh") public SessionResponse refresh(@Valid @RequestBody RefreshRequest r){return auth.refresh(r);}
  @PostMapping("/auth/logout") @ResponseStatus(HttpStatus.NO_CONTENT) public void logout(@Valid @RequestBody RefreshRequest r){auth.logout(r);}
  @GetMapping("/auth/me") public UserResponse me(){return auth.me();}

  // ---------- Clientes ----------
  @GetMapping("/clientes") @PreAuthorize("hasAuthority('PERM_clientes.ver')") public PageResponse<ClientResponse> clients(@RequestParam(required=false)String q,@RequestParam(required=false)Boolean activo,@RequestParam(defaultValue="false")boolean includeDeleted,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="nombre")String sortBy,@RequestParam(defaultValue="ASC")String direction){return api.clients(q,activo,includeDeleted,page,size,sortBy,direction);}
  @PostMapping("/clientes") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_clientes.crear')") public ClientResponse createClient(@Valid @RequestBody ClientRequest r){return api.createClient(r);}
  @GetMapping("/clientes/autocomplete") @PreAuthorize("hasAuthority('PERM_clientes.ver')") public List<AutocompleteResponse> clientAuto(@RequestParam String q){return api.clientAutocomplete(q);}
  @GetMapping("/clientes/{id}") @PreAuthorize("hasAuthority('PERM_clientes.ver')") public ClientResponse client(@PathVariable UUID id){return api.client(id);}
  @GetMapping("/clientes/{id}/datos-completos") @PreAuthorize("hasAuthority('PERM_clientes.completar_datos')") public ClientCompletionResponse clientCompletion(@PathVariable UUID id){return api.clientCompletion(id);}
  @PatchMapping("/clientes/{id}/datos-completos") @PreAuthorize("hasAuthority('PERM_clientes.completar_datos')") public ClientCompletionResponse completeClientData(@PathVariable UUID id,@Valid @RequestBody ClientCompletionRequest r){return api.completeClientData(id,r);}
  @PutMapping("/clientes/{id}") @PreAuthorize("hasAuthority('PERM_clientes.editar')") public ClientResponse client(@PathVariable UUID id,@Valid @RequestBody ClientRequest r){return api.updateClient(id,r);}
  @DeleteMapping("/clientes/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_clientes.eliminar')") public void clientDelete(@PathVariable UUID id){api.deleteClient(id);}

  // ---------- Motovehículos ----------
  @GetMapping("/motovehiculos") @PreAuthorize("hasAuthority('PERM_motos.ver')") public PageResponse<MotorcycleResponse> motocicletas(@RequestParam(required=false)String q,@RequestParam(required=false)UUID clienteId,@RequestParam(required=false)UUID marcaId,@RequestParam(required=false)String estado,@RequestParam(required=false)Boolean activo,@RequestParam(defaultValue="false")boolean includeDeleted,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="patente")String sortBy,@RequestParam(defaultValue="ASC")String direction){return api.motorcycles(q,clienteId,marcaId,estado,activo,includeDeleted,page,size,sortBy,direction);}
  @PostMapping("/motovehiculos") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_motos.crear')") public MotorcycleResponse createMoto(@Valid @RequestBody MotorcycleRequest r){return api.createMotorcycle(r);}
  @GetMapping("/motovehiculos/autocomplete") @PreAuthorize("hasAuthority('PERM_motos.ver')") public List<AutocompleteResponse> motoAuto(@RequestParam String q){return api.motorcycleAutocomplete(q);}
  @GetMapping("/motovehiculos/{id}") @PreAuthorize("hasAuthority('PERM_motos.ver')") public MotorcycleResponse moto(@PathVariable UUID id){return api.moto(id);}
  @PutMapping("/motovehiculos/{id}") @PreAuthorize("hasAuthority('PERM_motos.editar')") public MotorcycleResponse moto(@PathVariable UUID id,@Valid @RequestBody MotorcycleRequest r){return api.updateMotorcycle(id,r);}
  @DeleteMapping("/motovehiculos/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_motos.eliminar')") public void motoDelete(@PathVariable UUID id){api.deleteMotorcycle(id);}
  @PostMapping("/motovehiculos/{id}/ingreso") @PreAuthorize("hasAuthority('PERM_motos.ingresar_venta') or (hasAuthority('PERM_motos.ingresar_taller') and (#r.seccion == 'TALLER' or #r.seccion == 'Taller'))") public MotorcycleResponse motoIngreso(@PathVariable UUID id,@Valid @RequestBody IntakeRequest r){return api.ingresarMoto(id,r);}
  @DeleteMapping("/motovehiculos/{id}/ingreso") @PreAuthorize("hasAuthority('PERM_motos.circuito')") public MotorcycleResponse motoIngresoCancelar(@PathVariable UUID id,Authentication auth){return api.sacarMotoDelTaller(id,auth.getAuthorities().stream().anyMatch(a->"PERM_fichas.estado".equals(a.getAuthority())));}
  @PatchMapping("/motovehiculos/{id}/circuito") @PreAuthorize("hasAuthority('PERM_motos.circuito')") public MotorcycleResponse motoCircuito(@PathVariable UUID id,@Valid @RequestBody CircuitChangeRequest r){return api.cambiarCircuito(id,r);}
  @PostMapping("/motovehiculos/{id}/venta/completar") @PreAuthorize("hasAuthority('PERM_ventas.completar')") public MotorcycleResponse completarVenta(@PathVariable UUID id){return api.completarVenta(id);}
  @PatchMapping("/motovehiculos/{id}/config-service") @PreAuthorize("hasAuthority('PERM_motos.editar')") public MotorcycleResponse motoConfig(@PathVariable UUID id,@Valid @RequestBody MotoConfigServiceRequest r){return api.updateMotoConfig(id,r);}

  // ---------- Ventas ----------
  @GetMapping("/ventas") @PreAuthorize("hasAuthority('PERM_ventas.ver')") public PageResponse<VentaFichaResponse> ventasFicha(@RequestParam(required=false)String q,@RequestParam(required=false)UUID motoId,@RequestParam(required=false)String estado,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="createdAt")String sortBy,@RequestParam(defaultValue="DESC")String direction){return api.ventaFichas(q,motoId,estado,page,size,sortBy,direction);}
  @GetMapping("/ventas/{id}") @PreAuthorize("hasAuthority('PERM_ventas.ver')") public VentaFichaResponse ventaFicha(@PathVariable UUID id){return api.ventaFicha(id);}
  @PostMapping("/ventas/{id}/checklist/sincronizar") @PreAuthorize("hasAuthority('PERM_ventas.editar')") public VentaFichaResponse sincronizarVentaChecklist(@PathVariable UUID id){return api.sincronizarVentaChecklist(id);}
  @GetMapping("/motovehiculos/{id}/venta") @PreAuthorize("hasAuthority('PERM_ventas.ver')") public VentaFichaResponse ventaFichaPorMoto(@PathVariable UUID id){return api.ventaFichaPorMoto(id);}
  @PatchMapping("/ventas/{id}/items/{itemId}") @PreAuthorize("hasAuthority('PERM_ventas.editar')") public VentaFichaResponse ventaItem(@PathVariable UUID id,@PathVariable UUID itemId,@Valid @RequestBody VentaChecklistItemRequest r){return api.updateVentaChecklistItem(id,itemId,r);}
  @PutMapping("/ventas/{id}/comprador") @PreAuthorize("hasAuthority('PERM_ventas.comprador')") public VentaFichaResponse ventaComprador(@PathVariable UUID id,@Valid @RequestBody VentaCompradorRequest r){return api.updateVentaComprador(id,r);}
   @PostMapping("/ventas/{id}/transferencia") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_ventas.transferir')") public VentaFichaResponse ventaTransferencia(@PathVariable UUID id){return api.iniciarTransferenciaVenta(id);}
   @PostMapping("/ventas/{id}/transferencia/cancelar") @PreAuthorize("hasAuthority('PERM_ventas.transferir')") public VentaFichaResponse ventaCancelarTransferencia(@PathVariable UUID id){return api.cancelarTransferenciaVenta(id);}
   @PutMapping("/ventas/{id}/transferencia/cita") @PreAuthorize("hasAuthority('PERM_ventas.transferir')") public VentaFichaResponse ventaCita(@PathVariable UUID id,@Valid @RequestBody VentaCitaRequest r){return api.programarCitaVenta(id,r);}
  @PostMapping("/ventas/{id}/transferencia/asistencia") @PreAuthorize("hasAuthority('PERM_ventas.transferir')") public VentaFichaResponse ventaAsistencia(@PathVariable UUID id){return api.registrarAsistenciaVenta(id);}
  @PostMapping("/ventas/{id}/completar") @PreAuthorize("hasAuthority('PERM_ventas.completar')") public VentaFichaResponse ventaCompletar(@PathVariable UUID id){return api.completarFichaVenta(id);}

  // ---------- Imagen de la moto (miniatura o versión completa; el v= de la URL solo invalida la caché) ----------
  @PutMapping("/motovehiculos/{id}/imagen") @PreAuthorize("hasAuthority('PERM_motos.editar')") public VehicleImageResponse motoImage(@PathVariable UUID id,@Valid @RequestBody VehicleImageRequest r){return api.setVehicleImage(id,r);}
  @DeleteMapping("/motovehiculos/{id}/imagen") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_motos.editar')") public void motoImageDelete(@PathVariable UUID id){api.deleteVehicleImage(id);}
  @GetMapping("/motovehiculos/{id}/imagen") @PreAuthorize("hasAuthority('PERM_motos.ver')") public ResponseEntity<byte[]> motoImage(@PathVariable UUID id,@RequestParam(defaultValue="miniatura")String tamano){
    if (!Set.of("miniatura","completa").contains(tamano)) throw new BusinessException(400, "Tamaño de imagen inválido");
    VehicleImageFile image=api.vehicleImage(id,tamano);
    return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable()).contentType(MediaType.parseMediaType(image.contentType())).body(image.content());
  }

  // ---------- Perfiles (una vista integral por moto) ----------
  @GetMapping("/perfiles") @PreAuthorize("hasAuthority('PERM_motos.ver')") public PageResponse<ProfileResponse> profiles(@RequestParam(required=false)String q,@RequestParam(required=false)String dominio,@RequestParam(required=false)String moto,@RequestParam(required=false)String cliente,@RequestParam(required=false)String estado,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="patente")String sortBy,@RequestParam(defaultValue="ASC")String direction){return api.profiles(q,dominio,moto,cliente,estado,page,size,sortBy,direction);}
  @PostMapping("/perfiles") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_motos.crear')") public ProfileResponse createProfile(@Valid @RequestBody ProfileRequest r){return api.createProfile(r);}
  @GetMapping("/perfiles/{id}") @PreAuthorize("hasAuthority('PERM_motos.ver')") public ProfileResponse profile(@PathVariable UUID id){return api.profile(id);}

  // ---------- Propietarios ----------
  @GetMapping("/motovehiculos/{id}/propietarios") @PreAuthorize("hasAuthority('PERM_motos.ver')") public List<OwnerResponse> owners(@PathVariable UUID id){return api.owners(id);}
  @GetMapping("/motovehiculos/{id}/transferencias") @PreAuthorize("hasAuthority('PERM_transferencias.ver')") public List<TransferResponse> transfersForMotorcycle(@PathVariable UUID id){return api.transfersForMotorcycle(id);}
  @GetMapping("/transferencias") @PreAuthorize("hasAuthority('PERM_transferencias.ver')") public PageResponse<TransferResponse> transfers(@RequestParam(required=false)String q,@RequestParam(required=false)LocalDate fechaDesde,@RequestParam(required=false)LocalDate fechaHasta,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="fechaTransferencia")String sortBy,@RequestParam(defaultValue="DESC")String direction){return api.transfers(q,fechaDesde,fechaHasta,page,size,sortBy,direction);}

  // ---------- Service ----------
  @GetMapping("/motovehiculos/{id}/services") @PreAuthorize("hasAuthority('PERM_services.ver')") public List<ServiceResponse> services(@PathVariable UUID id){return api.services(id);}
  @GetMapping("/motovehiculos/{id}/services/historial") @PreAuthorize("hasAuthority('PERM_services.ver')") public PageResponse<ServiceResponse> serviceHistory(@PathVariable UUID id,@RequestParam(required=false)LocalDate fechaDesde,@RequestParam(required=false)LocalDate fechaHasta,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size,@RequestParam(defaultValue="fecha")String sortBy,@RequestParam(defaultValue="DESC")String direction){return api.serviceHistory(id,fechaDesde,fechaHasta,page,size,sortBy,direction);}
  @PostMapping("/motovehiculos/{id}/services") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_services.registrar')") public ServiceResponse addService(@PathVariable UUID id,@Valid @RequestBody ServiceRequest r){return api.addService(id,r);}
  @PutMapping("/motovehiculos/{id}/services/{serviceId}") @PreAuthorize("hasAuthority('PERM_services.editar')") public ServiceResponse updateService(@PathVariable UUID id,@PathVariable UUID serviceId,@Valid @RequestBody ServiceUpdateRequest r){return api.updateService(id,serviceId,r);}
  @GetMapping("/services/proximos") @PreAuthorize("hasAuthority('PERM_services.ver')") public List<NextServiceResponse> nextServices(){return api.nextServices();}

  // ---------- Fichas de trabajo ----------
  @GetMapping("/fichas") @PreAuthorize(VER_FICHAS) public PageResponse<FichaResponse> fichas(@RequestParam(required=false)String q,@RequestParam(required=false)UUID clienteId,@RequestParam(required=false)UUID motoId,@RequestParam(required=false)String patente,@RequestParam(required=false)String estado,@RequestParam(required=false)String estadoPago,@RequestParam(required=false)LocalDate fechaDesde,@RequestParam(required=false)LocalDate fechaHasta,@RequestParam(defaultValue="false")boolean includeDeleted,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="fechaIngreso")String sortBy,@RequestParam(defaultValue="DESC")String direction){return api.fichas(q,clienteId,motoId,patente,estado,estadoPago,fechaDesde,fechaHasta,includeDeleted,page,size,sortBy,direction);}
  @PostMapping("/fichas") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_fichas.crear')") public FichaResponse createFicha(@Valid @RequestBody FichaRequest r){return api.createFicha(r);}
  @GetMapping("/fichas/{id}") @PreAuthorize("hasAuthority('PERM_fichas.ver')") public FichaResponse ficha(@PathVariable UUID id){return api.ficha(id);}
  @PutMapping("/fichas/{id}") @PreAuthorize("hasAuthority('PERM_fichas.editar')") public FichaResponse updateFicha(@PathVariable UUID id,@Valid @RequestBody FichaRequest r){return api.updateFicha(id,r);}
  @DeleteMapping("/fichas/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_fichas.eliminar') and (#conservarPagos or (hasAuthority('PERM_pagos.anular') and hasAuthority('PERM_pedidos.eliminar')))") public void fichaDelete(@PathVariable UUID id,@RequestParam(defaultValue="true")boolean conservarPagos){api.deleteFicha(id,conservarPagos);}
  @PostMapping("/fichas/{id}/restaurar") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_fichas.eliminar')") public void fichaRestore(@PathVariable UUID id){api.restoreFicha(id);}
  @PatchMapping("/fichas/{id}/estado") @PreAuthorize("hasAuthority('PERM_fichas.estado')") public FichaResponse fichaState(@PathVariable UUID id,@Valid @RequestBody StateRequest r){return api.fichaState(id,r);}
  @PostMapping("/fichas/{id}/entregar") @PreAuthorize("hasAuthority('PERM_fichas.entregar')") public FichaResponse fichaEntrega(@PathVariable UUID id){return api.entregarFicha(id);}
  @GetMapping("/fichas/{id}/pagos") @PreAuthorize("hasAuthority('PERM_fichas.ver')") public List<PagoResponse> fichaPagos(@PathVariable UUID id){return api.fichaPagos(id);}
  @PostMapping("/fichas/{id}/pagos") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_pagos.registrar')") public PagoResponse fichaPago(@PathVariable UUID id,@Valid @RequestBody PagoRegistroRequest r){return api.registrarFichaPago(id,r);}
  @PostMapping("/fichas/{id}/pagos/{pagoId}/anular") @PreAuthorize("hasAuthority('PERM_pagos.anular')") public PagoResponse anularFichaPago(@PathVariable UUID id,@PathVariable UUID pagoId){return api.anularFichaPago(id,pagoId);}
  @GetMapping("/fichas/{id}/repuestos") @PreAuthorize("hasAuthority('PERM_fichas.ver')") public List<RepuestoResponse> fichaRepuestos(@PathVariable UUID id){return api.repuestosFicha(id);}

  @GetMapping("/fichas/{id}/trabajos") @PreAuthorize("hasAuthority('PERM_fichas.ver')") public List<FichaTrabajoResponse> fichaTrabajos(@PathVariable UUID id){return api.ficha(id).trabajos();}
  @PostMapping("/fichas/{id}/trabajos") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_fichas.editar')") public FichaResponse addTrabajo(@PathVariable UUID id,@Valid @RequestBody FichaTrabajoRequest r){return api.addTrabajo(id,r);}
  @PutMapping("/fichas/{id}/trabajos/{trabajoId}") @PreAuthorize("hasAuthority('PERM_fichas.editar')") public FichaResponse updateTrabajo(@PathVariable UUID id,@PathVariable UUID trabajoId,@Valid @RequestBody FichaTrabajoRequest r){return api.updateTrabajo(id,trabajoId,r);}
  @PostMapping("/fichas/{id}/trabajos/marcar-todos") @PreAuthorize("hasAuthority('PERM_fichas.marcar_trabajos')") public FichaResponse fichaTrabajosMarcarTodos(@PathVariable UUID id){return api.markAllTrabajosDone(id);}
  @DeleteMapping("/fichas/{id}/trabajos/{trabajoId}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_fichas.editar')") public void trabajoDelete(@PathVariable UUID id,@PathVariable UUID trabajoId){api.deleteTrabajo(id,trabajoId);}
  @PatchMapping("/fichas/{id}/trabajos/{trabajoId}/estado") @PreAuthorize("hasAuthority('PERM_fichas.editar')") public FichaResponse trabajoState(@PathVariable UUID id,@PathVariable UUID trabajoId,@Valid @RequestBody StateRequest r){return api.trabajoState(id,trabajoId,r);}

  @PostMapping("/fichas/{id}/fotos") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_fichas.editar')") public PhotoResponse photo(@PathVariable UUID id,@Valid @RequestBody PhotoRequest r){return api.createPhoto(id,r);}
  @GetMapping("/fichas/{id}/fotos/{fotoId}") @PreAuthorize("hasAuthority('PERM_fichas.ver')") public ResponseEntity<byte[]> photo(@PathVariable UUID id,@PathVariable UUID fotoId){FichaFoto photo=api.photo(id,fotoId);return ResponseEntity.ok().contentType(MediaType.parseMediaType(photo.contentType)).body(photo.content);}
  @GetMapping(value="/fichas/{id}/pdf",produces=MediaType.APPLICATION_PDF_VALUE) @PreAuthorize("hasAuthority('PERM_fichas.ver')") public ResponseEntity<byte[]> pdf(@PathVariable UUID id)throws Exception{return attachment("ficha-"+id+".pdf",MediaType.APPLICATION_PDF,FichaPdfRenderer.render(api.ficha(id),api.repuestosFicha(id)));}

  // ---------- Revisión final de entrega ----------
  @GetMapping("/fichas/{id}/revision") @PreAuthorize("hasAuthority('PERM_fichas.ver')") public RevisionResponse revision(@PathVariable UUID id){return api.revision(id);}
  @PostMapping("/fichas/{id}/revision/preparar") @PreAuthorize("hasAuthority('PERM_fichas.editar')") public RevisionResponse prepararRevision(@PathVariable UUID id){return api.prepararRevision(id);}
  @PatchMapping("/fichas/{id}/revision/controles/{controlId}") @PreAuthorize("hasAuthority('PERM_revision.controlar')") public RevisionResponse revisionControl(@PathVariable UUID id,@PathVariable UUID controlId,@Valid @RequestBody RevisionControlRequest r){return api.updateControlEstado(id,controlId,r);}
  @PostMapping("/fichas/{id}/revision/controles/marcar-todos") @PreAuthorize("hasAuthority('PERM_revision.controlar')") public RevisionResponse revisionControlesMarcarTodos(@PathVariable UUID id){return api.markAllControlsReviewed(id);}
  @PostMapping("/fichas/{id}/revision/aprobar") @PreAuthorize("hasAuthority('PERM_revision.aprobar')") public RevisionResponse aprobarRevision(@PathVariable UUID id,@Valid @RequestBody RevisionAprobarRequest r){return api.aprobarRevision(id,r);}

  // ---------- Pedidos de repuestos (piezas y accesorios) ----------
  @GetMapping("/repuestos") @PreAuthorize("hasAuthority('PERM_pedidos.ver')") public PageResponse<RepuestoResponse> repuestos(@RequestParam(required=false)String estado,@RequestParam(required=false)String estadoPago,@RequestParam(required=false)UUID motoId,@RequestParam(required=false)UUID clienteId,@RequestParam(required=false)String q,@RequestParam(required=false)LocalDate fechaDesde,@RequestParam(required=false)LocalDate fechaHasta,@RequestParam(defaultValue="false")boolean includeDeleted,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="fecha")String sortBy,@RequestParam(defaultValue="DESC")String direction){return api.repuestos(estado,estadoPago,motoId,clienteId,q,fechaDesde,fechaHasta,includeDeleted,page,size,sortBy,direction);}
  @PostMapping("/repuestos") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_pedidos.crear')") public RepuestoResponse createRepuesto(@Valid @RequestBody RepuestoRequest r){return api.createRepuesto(r);}
  @GetMapping("/repuestos/{id}") @PreAuthorize("hasAuthority('PERM_pedidos.ver')") public RepuestoResponse repuesto(@PathVariable UUID id){return api.repuesto(id);}
  @PutMapping("/repuestos/{id}") @PreAuthorize("hasAuthority('PERM_pedidos.editar')") public RepuestoResponse updateRepuesto(@PathVariable UUID id,@Valid @RequestBody RepuestoRequest r){return api.updateRepuesto(id,r);}
  @DeleteMapping("/repuestos/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_pedidos.eliminar')") public void repuestoDelete(@PathVariable UUID id){api.deleteRepuesto(id);}
  @PatchMapping("/repuestos/{id}/estado") @PreAuthorize("hasAuthority('PERM_pedidos.estado')") public RepuestoResponse repuestoState(@PathVariable UUID id,@Valid @RequestBody StateRequest r){return api.repuestoEstado(id,r);}
  @GetMapping("/repuestos/{id}/pagos") @PreAuthorize("hasAuthority('PERM_pedidos.ver')") public List<PagoResponse> repuestoPagos(@PathVariable UUID id){return api.repuestoPagos(id);}
  @PostMapping("/repuestos/{id}/pagos") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_pagos.registrar')") public PagoResponse repuestoPago(@PathVariable UUID id,@Valid @RequestBody PagoRegistroRequest r){return api.registrarRepuestoPago(id,r);}
  @PostMapping("/repuestos/{id}/pagos/{pagoId}/anular") @PreAuthorize("hasAuthority('PERM_pagos.anular')") public PagoResponse anularRepuestoPago(@PathVariable UUID id,@PathVariable UUID pagoId){return api.anularRepuestoPago(id,pagoId);}
  @PatchMapping("/repuestos/{id}/items/estado") @PreAuthorize("hasAuthority('PERM_pedidos.estado')") public RepuestoResponse repuestoItemsState(@PathVariable UUID id,@Valid @RequestBody StateRequest r){return api.repuestoItemsEstado(id,r);}
  @PatchMapping("/repuestos/{id}/items/{itemId}/estado") @PreAuthorize("hasAuthority('PERM_pedidos.estado')") public RepuestoResponse repuestoItemState(@PathVariable UUID id,@PathVariable UUID itemId,@Valid @RequestBody StateRequest r){return api.repuestoItemEstado(id,itemId,r);}
  @PutMapping("/repuestos/{id}/items/{itemId}") @PreAuthorize("hasAuthority('PERM_pedidos.editar')") public RepuestoResponse updateRepuestoItem(@PathVariable UUID id,@PathVariable UUID itemId,@Valid @RequestBody RepuestoItemRequest r){return api.updateRepuestoItem(id,itemId,r);}
  @DeleteMapping("/repuestos/{id}/items/{itemId}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_pedidos.editar')") public void repuestoItemDelete(@PathVariable UUID id,@PathVariable UUID itemId){api.deleteRepuestoItem(id,itemId);}

  // ---------- Auditoría / reportes / dashboard ----------
  @GetMapping("/auditoria") @PreAuthorize("hasAuthority('PERM_auditoria.ver')") public PageResponse<AuditResponse> audit(@RequestParam(required=false)String q,@RequestParam(required=false)UUID usuarioId,@RequestParam(required=false)String modulo,@RequestParam(required=false)String accion,@RequestParam(required=false)Instant fechaDesde,@RequestParam(required=false)Instant fechaHasta,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="50")int size){return api.audits(q,usuarioId,modulo,accion,fechaDesde,fechaHasta,page,size);}
  @GetMapping("/reportes/facturacion") @PreAuthorize("hasAuthority('PERM_reportes.ver')") public List<BillingMonthResponse> billing(){return api.billing();}
  @GetMapping("/dashboard") @PreAuthorize("hasAuthority('PERM_dashboard.ver')") public DashboardResponse dashboard(@RequestParam(required=false)LocalDate fechaDesde,@RequestParam(required=false)LocalDate fechaHasta){return api.dashboard(fechaDesde,fechaHasta);}
  @GetMapping("/dashboard/taller") @PreAuthorize("hasAuthority('PERM_dashboard.ver')") public TallerResponse taller(){return api.taller();}
  @GetMapping("/dashboard/fichas") @PreAuthorize("hasAuthority('PERM_dashboard.ver')") public DashboardFichasResponse dashboardFichas(){return api.dashboardFichas();}
  @GetMapping("/dashboard/ventas") @PreAuthorize("hasAuthority('PERM_dashboard.ver')") public VentaResponse ventas(){return api.ventas();}

  // ---------- Configuración ----------
  @GetMapping("/configuracion/trabajos") @PreAuthorize("hasAuthority('PERM_trabajos.ver')") public List<TrabajoCatalogoResponse> trabajos(@RequestParam(required=false)String q, @RequestParam(required=false)Boolean activo, @RequestParam(defaultValue="false")boolean includeDeleted){return api.trabajos(q,activo,includeDeleted);}
  @GetMapping("/configuracion/trabajos/autocomplete") @PreAuthorize("hasAuthority('PERM_trabajos.ver')") public List<TrabajoCatalogoResponse> trabajosAutocomplete(@RequestParam(defaultValue="") String q){return api.trabajosAutocomplete(q);}
  @GetMapping("/configuracion/trabajos/sugerencias") @PreAuthorize("hasAuthority('PERM_trabajos.ver')") public List<TrabajoSugerenciaResponse> trabajosSugerencias(){return api.trabajosSugerencias();}
  @PostMapping("/configuracion/trabajos") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_trabajos.crear')") public TrabajoCatalogoResponse createTrabajo(@Valid @RequestBody TrabajoCatalogoRequest r){return api.createTrabajo(r);}
  @PutMapping("/configuracion/trabajos/{id}") @PreAuthorize("hasAuthority('PERM_trabajos.editar')") public TrabajoCatalogoResponse updateTrabajo(@PathVariable UUID id, @Valid @RequestBody TrabajoCatalogoRequest r){return api.updateTrabajoCatalogo(id,r);}
  @DeleteMapping("/configuracion/trabajos/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_trabajos.eliminar')") public void deleteTrabajo(@PathVariable UUID id){api.deleteTrabajoCatalogo(id);}
  @GetMapping("/tipo-cambio/dolar") @PreAuthorize("hasAuthority('PERM_fichas.crear') or hasAuthority('PERM_fichas.editar')") public List<ExchangeRateResponse> exchangeRates(){return api.exchangeRates();}
  @GetMapping("/configuracion/controles") @PreAuthorize("hasAuthority('PERM_controles.ver')") public List<ControlResponse> controls(@RequestParam(defaultValue="false")boolean includeDeleted){return api.controls(includeDeleted);}
  @PostMapping("/configuracion/controles") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_controles.crear')") public ControlResponse control(@Valid @RequestBody ControlRequest r){return api.createControl(r);}
  @PutMapping("/configuracion/controles/{id}") @PreAuthorize("hasAuthority('PERM_controles.editar')") public ControlResponse control(@PathVariable UUID id,@Valid @RequestBody ControlRequest r){return api.updateControl(id,r);}
  @DeleteMapping("/configuracion/controles/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_controles.eliminar')") public void controlDelete(@PathVariable UUID id){api.deleteControl(id);}

  @GetMapping("/configuracion/ventas/checklist") @PreAuthorize("hasAuthority('PERM_checklist_venta.ver')") public List<VentaChecklistPlantillaResponse> ventaChecklist(@RequestParam(defaultValue="false")boolean includeDeleted){return api.ventaChecklistPlantillas(includeDeleted);}
  @PostMapping("/configuracion/ventas/checklist") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_checklist_venta.crear')") public VentaChecklistPlantillaResponse ventaChecklist(@Valid @RequestBody VentaChecklistPlantillaRequest r){return api.createVentaChecklistPlantilla(r);}
  @PutMapping("/configuracion/ventas/checklist/{id}") @PreAuthorize("hasAuthority('PERM_checklist_venta.editar')") public VentaChecklistPlantillaResponse ventaChecklist(@PathVariable UUID id,@Valid @RequestBody VentaChecklistPlantillaRequest r){return api.updateVentaChecklistPlantilla(id,r);}
  @DeleteMapping("/configuracion/ventas/checklist/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_checklist_venta.eliminar')") public void ventaChecklistDelete(@PathVariable UUID id){api.deleteVentaChecklistPlantilla(id);}

  @GetMapping("/configuracion/marcas-moto") @PreAuthorize("hasAuthority('PERM_marcas.ver')") public List<NamedResponse> brands(@RequestParam(defaultValue="false")boolean includeDeleted){return api.brands(includeDeleted);}
  @PostMapping("/configuracion/marcas-moto") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_marcas.crear')") public NamedResponse createBrand(@Valid @RequestBody NameRequest r){return api.createBrand(r);}
  @PutMapping("/configuracion/marcas-moto/{id}") @PreAuthorize("hasAuthority('PERM_marcas.editar')") public NamedResponse updateBrand(@PathVariable UUID id,@Valid @RequestBody NameRequest r){return api.updateBrand(id,r);}
  @DeleteMapping("/configuracion/marcas-moto/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_marcas.eliminar')") public void brandDelete(@PathVariable UUID id){api.deleteBrand(id);}

  @GetMapping("/configuracion/categorias") @PreAuthorize("hasAuthority('PERM_categorias.ver')") public List<NamedResponse> categorias(@RequestParam(defaultValue="false")boolean includeDeleted){return api.categorias(includeDeleted);}
  @PostMapping("/configuracion/categorias") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_categorias.crear')") public NamedResponse createCategoria(@Valid @RequestBody NameRequest r){return api.createCategoria(r);}
  @PutMapping("/configuracion/categorias/{id}") @PreAuthorize("hasAuthority('PERM_categorias.editar')") public NamedResponse updateCategoria(@PathVariable UUID id,@Valid @RequestBody NameRequest r){return api.updateCategoria(id,r);}
  @DeleteMapping("/configuracion/categorias/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_categorias.eliminar')") public void categoriaDelete(@PathVariable UUID id){api.deleteCategoria(id);}

  @GetMapping("/configuracion/usuarios") @PreAuthorize("hasAuthority('PERM_usuarios.ver')") public List<UserResponse> users(@RequestParam(defaultValue="false")boolean includeDeleted){return api.users(includeDeleted);}
  @PostMapping("/configuracion/usuarios") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_usuarios.crear')") public UserResponse createUser(@Valid @RequestBody UserRequest r){return api.createUser(r);}
  @PutMapping("/configuracion/usuarios/{id}") @PreAuthorize("hasAuthority('PERM_usuarios.editar')") public UserResponse updateUser(@PathVariable UUID id,@Valid @RequestBody UserRequest r){return api.updateUser(id,r);}
  @DeleteMapping("/configuracion/usuarios/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_usuarios.eliminar')") public void userDelete(@PathVariable UUID id){api.deleteUser(id);}

  // ---------- Exports ----------
  @GetMapping("/configuracion/roles") @PreAuthorize("hasAuthority('PERM_roles.ver')") public List<RolResponse> roles(@RequestParam(defaultValue="false")boolean includeDeleted){return api.roles(includeDeleted);}
  @GetMapping("/configuracion/roles/permisos") @PreAuthorize("hasAuthority('PERM_roles.ver')") public List<PermisoModuloResponse> permisosCatalogo(){return api.permisosCatalogo();}
  @PostMapping("/configuracion/roles") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAuthority('PERM_roles.crear')") public RolResponse createRol(@Valid @RequestBody RolRequest r){return api.createRol(r);}
  @PutMapping("/configuracion/roles/{id}") @PreAuthorize("hasAuthority('PERM_roles.editar')") public RolResponse updateRol(@PathVariable UUID id,@Valid @RequestBody RolRequest r){return api.updateRol(id,r);}
  @DeleteMapping("/configuracion/roles/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasAuthority('PERM_roles.eliminar')") public void deleteRol(@PathVariable UUID id){api.deleteRol(id);}
  @GetMapping("/clientes/export.xlsx") @PreAuthorize("hasAuthority('PERM_clientes.ver')") public ResponseEntity<byte[]> clientExport(@RequestParam(required=false)String q,@RequestParam(required=false)Boolean activo,@RequestParam(defaultValue="false")boolean includeDeleted,@RequestParam(defaultValue="nombre")String sortBy,@RequestParam(defaultValue="ASC")String direction,@RequestParam(required=false)String columns)throws Exception{return excel("clientes",all(n->api.clients(q,activo,includeDeleted,n,100,sortBy,direction).content()),columns);}
  @GetMapping("/motovehiculos/export.xlsx") @PreAuthorize("hasAuthority('PERM_motos.ver')") public ResponseEntity<byte[]> motoExport(@RequestParam(required=false)String q,@RequestParam(required=false)UUID clienteId,@RequestParam(required=false)UUID marcaId,@RequestParam(required=false)String estado,@RequestParam(required=false)Boolean activo,@RequestParam(defaultValue="false")boolean includeDeleted,@RequestParam(defaultValue="patente")String sortBy,@RequestParam(defaultValue="ASC")String direction,@RequestParam(required=false)String columns)throws Exception{return excel("motovehiculos",all(n->api.motorcycles(q,clienteId,marcaId,estado,activo,includeDeleted,n,100,sortBy,direction).content()),columns);}
  @GetMapping("/fichas/export.xlsx") @PreAuthorize(VER_FICHAS) public ResponseEntity<byte[]> fichasExport(@RequestParam(required=false)String q,@RequestParam(required=false)UUID clienteId,@RequestParam(required=false)UUID motoId,@RequestParam(required=false)String patente,@RequestParam(required=false)String estado,@RequestParam(required=false)String estadoPago,@RequestParam(required=false)LocalDate fechaDesde,@RequestParam(required=false)LocalDate fechaHasta,@RequestParam(defaultValue="false")boolean includeDeleted,@RequestParam(defaultValue="fechaIngreso")String sortBy,@RequestParam(defaultValue="DESC")String direction,@RequestParam(required=false)String columns)throws Exception{return excel("fichas",all(n->api.fichas(q,clienteId,motoId,patente,estado,estadoPago,fechaDesde,fechaHasta,includeDeleted,n,100,sortBy,direction).content()),columns);}
  @GetMapping("/repuestos/export.xlsx") @PreAuthorize("hasAuthority('PERM_pedidos.ver')") public ResponseEntity<byte[]> repuestosExport(@RequestParam(required=false)String estado,@RequestParam(required=false)String estadoPago,@RequestParam(required=false)UUID motoId,@RequestParam(required=false)UUID clienteId,@RequestParam(required=false)String q,@RequestParam(required=false)LocalDate fechaDesde,@RequestParam(required=false)LocalDate fechaHasta,@RequestParam(defaultValue="false")boolean includeDeleted,@RequestParam(defaultValue="fecha")String sortBy,@RequestParam(defaultValue="DESC")String direction,@RequestParam(required=false)String columns)throws Exception{return excel("repuestos",all(n->api.repuestos(estado,estadoPago,motoId,clienteId,q,fechaDesde,fechaHasta,includeDeleted,n,100,sortBy,direction).content()),columns);}
  @GetMapping("/transferencias/export.xlsx") @PreAuthorize("hasAuthority('PERM_transferencias.ver')") public ResponseEntity<byte[]> transfersExport(@RequestParam(required=false)String q,@RequestParam(required=false)LocalDate fechaDesde,@RequestParam(required=false)LocalDate fechaHasta,@RequestParam(defaultValue="fechaTransferencia")String sortBy,@RequestParam(defaultValue="DESC")String direction,@RequestParam(required=false)String columns)throws Exception{return excel("transferencias",all(n->api.transfers(q,fechaDesde,fechaHasta,n,100,sortBy,direction).content()),columns);}

  private <T> List<T> all(Function<Integer,List<T>> get){List<T> r=new ArrayList<>();for(int p=0;;p++){List<T> part=get.apply(p);r.addAll(part);if(part.size()<100)return r;}}
  private ResponseEntity<byte[]> excel(String name,List<?> rows,String requestedColumns)throws Exception{
    record Col(String header,String kind,Function<Object,String> value){}
    List<Col> cols;
    switch(name){
      case "clientes" -> cols=List.of(
        new Col("Nombre","text",o->str(((ClientResponse)o).nombre())),
        new Col("Documento","text",o->str(((ClientResponse)o).documento())),
        new Col("Teléfono","text",o->str(((ClientResponse)o).telefono())),
        new Col("Email","text",o->str(((ClientResponse)o).email())),
        new Col("Dirección","text",o->str(((ClientResponse)o).direccion())),
        new Col("Estado","text",o->((ClientResponse)o).activo()?"Activo":"Baja"),
        new Col("Motos","number",o->String.valueOf(((ClientResponse)o).motos())));
      case "motovehiculos" -> cols=List.of(
        new Col("Patente","text",o->str(((MotorcycleResponse)o).patente())),
        new Col("Marca","text",o->str(((MotorcycleResponse)o).marca())),
        new Col("Modelo","text",o->str(((MotorcycleResponse)o).modelo())),
        new Col("Propietario","text",o->str(((MotorcycleResponse)o).propietario())),
        new Col("Año","number",o->((MotorcycleResponse)o).anio()==null?"":String.valueOf(((MotorcycleResponse)o).anio())),
        new Col("Kilómetros","number",o->((MotorcycleResponse)o).kilometraje()==null?"":String.valueOf(((MotorcycleResponse)o).kilometraje())),
       new Col("Estado","text",o->str(((MotorcycleResponse)o).estado())));
       case "transferencias" -> cols=List.of(
         new Col("Patente","text",o->str(((TransferResponse)o).patente())),
         new Col("Moto","text",o->str(((TransferResponse)o).moto())),
         new Col("Fecha","date",o->dateVal(((TransferResponse)o).fechaTransferencia())),
         new Col("Cliente anterior","text",o->str(((TransferResponse)o).clienteAnterior())),
         new Col("Cliente nuevo","text",o->str(((TransferResponse)o).clienteNuevo())),
         new Col("Observaciones","text",o->str(((TransferResponse)o).observaciones())));
       case "fichas" -> cols=List.of(
        new Col("Número","text",o->str(((FichaResponse)o).numero())),
        new Col("Cliente","text",o->str(((FichaResponse)o).cliente())),
        new Col("Moto","text",o->str(((FichaResponse)o).moto())),
        new Col("Patente","text",o->str(((FichaResponse)o).patente())),
        new Col("Ingreso","date",o->dateVal(((FichaResponse)o).fechaIngreso())),
        new Col("Estimada","date",o->dateVal(((FichaResponse)o).fechaEntregaEstimada())),
        new Col("Estado","text",o->str(((FichaResponse)o).estado())),
        new Col("Pago","text",o->str(((FichaResponse)o).estadoPago())),
        new Col("Total","number",o->((FichaResponse)o).total().toPlainString()),
        new Col("Total US$","number",o->((FichaResponse)o).totalUsd().toPlainString()),
        new Col("Trabajos","text",o->fichaTrabajos(((FichaResponse)o).trabajos())));
      default -> cols=List.of(
        new Col("Número","text",o->str(((RepuestoResponse)o).numero())),
        new Col("Fecha","date",o->dateVal(((RepuestoResponse)o).fecha())),
        new Col("Cliente","text",o->str(((RepuestoResponse)o).cliente())),
        new Col("Patente","text",o->str(((RepuestoResponse)o).patente())),
        new Col("Proveedor","text",o->str(((RepuestoResponse)o).proveedor())),
        new Col("Estado","text",o->str(((RepuestoResponse)o).estado())),
        new Col("Pago","text",o->str(((RepuestoResponse)o).estadoPago())),
        new Col("Total costo","number",o->((RepuestoResponse)o).totalCosto().toPlainString()),
        new Col("Total venta","number",o->((RepuestoResponse)o).totalVenta().toPlainString()),
        new Col("Total costo USD","number",o->((RepuestoResponse)o).totalCostoUsd().toPlainString()),
        new Col("Total venta USD","number",o->((RepuestoResponse)o).totalVentaUsd().toPlainString()),
        new Col("Ítems","text",o->repuestoItems(((RepuestoResponse)o).items())));
    }
     if (requestedColumns != null && !requestedColumns.isBlank()) {
       Set<String> requested = Arrays.stream(requestedColumns.split(",")).map(String::trim).filter(value -> !value.isBlank()).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
       cols = cols.stream().filter(column -> requested.contains(column.header())).toList();
       if (cols.isEmpty()) throw new BusinessException(400, "No hay columnas exportables seleccionadas");
     }
     try(XSSFWorkbook wb=new XSSFWorkbook()){
      var sheet=wb.createSheet(name);
      var header=sheet.createRow(0);
      for(int c=0;c<cols.size();c++)header.createCell(c).setCellValue(cols.get(c).header());
      var multiline=wb.createCellStyle(); multiline.setWrapText(true);
      for(int r=0;r<rows.size();r++){
        var row=sheet.createRow(r+1);
        for(int c=0;c<cols.size();c++){
          String v=cols.get(c).value().apply(rows.get(r));
          if("number".equals(cols.get(c).kind())){try{row.createCell(c).setCellValue(Double.parseDouble(v.replace(',','.')));}catch(Exception e){row.createCell(c).setCellValue(v);}}
          else{var cell=row.createCell(c);cell.setCellValue(v);if(v.indexOf('\n')>=0)cell.setCellStyle(multiline);}
        }
      }
      for(int c=0;c<cols.size();c++)sheet.autoSizeColumn(c);
      try(ByteArrayOutputStream out=new ByteArrayOutputStream()){wb.write(out);return attachment(name+".xlsx",MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),out.toByteArray());}
    }}
  private String str(String v){return v==null||v.isBlank()?"":v.trim();}
  private String dateVal(LocalDate d){return d==null?"":d.toString();}
  private String fichaTrabajos(List<FichaTrabajoResponse> items){if(items==null||items.isEmpty())return "";return String.join(" | ",items.stream().map(i->i.descripcion()).toList());}
  private String repuestoItems(List<RepuestoItemResponse> items){if(items==null||items.isEmpty())return "—";return String.join(" | ",items.stream().map(i->DecimalFormat(i.cantidad())+"x "+i.descripcion()).toList());}
  private String DecimalFormat(BigDecimal value){return value==null?"0":value.stripTrailingZeros().toPlainString();}
  private ResponseEntity<byte[]> attachment(String name,MediaType type,byte[] body){return ResponseEntity.ok().contentType(type).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+name+"\"").body(body);}
}
