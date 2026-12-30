package com.avianto.back;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;

class OperationalIntegrityTest {
  private final DataRepository db = mock(DataRepository.class);
  private final ApiService api = new ApiService(db, mock(PasswordEncoder.class), mock(ExchangeRateService.class));

  @Test
  void edicionEntregadaRespetaPlazoSinReingresarMoto() {
    Ficha ficha = fichaParaPago("100.00");
    ficha.estado = FichaState.ENTREGADA;
    ficha.fechaCierre = java.time.Instant.now().plusSeconds(60);
    ficha.cliente.activo = true;
    Motovehiculo moto = ficha.motovehiculo;
    moto.ingresada = false;
    moto.kilometraje = 500;
    moto.estadoOperativo = MotoState.ENTREGADA;
    PropietarioMoto owner = new PropietarioMoto();
    owner.cliente = ficha.cliente;
    when(db.one(anyString(), eq(PropietarioMoto.class), anyMap())).thenReturn(owner);
    when(db.get(Cliente.class, ficha.cliente.id)).thenReturn(ficha.cliente);
    when(db.get(Motovehiculo.class, moto.id)).thenReturn(moto);
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    var trabajo = new ApiDtos.FichaTrabajoRequest("Trabajo 0", BigDecimal.TEN, BigDecimal.ZERO, "Realizado", null, ficha.trabajos.getFirst().id);
    var request = new ApiDtos.FichaRequest(ficha.cliente.id, moto.id, null, null, 100, null, "Nota", BigDecimal.ZERO, false, List.of(trabajo));
    api.updateFicha(ficha.id, request);
    ficha.fechaCierre = java.time.Instant.EPOCH;
    assertThrows(BusinessException.class, () -> api.updateFicha(ficha.id, request));
    ApiService servicio = spy(api);
    AppUser admin = new AppUser();
    admin.rol = rolDeSistema(Permisos.CODIGO_ADMINISTRACION);
    doReturn(admin).when(servicio).actor();
    servicio.updateFicha(ficha.id, request);
    assertEquals(java.time.Instant.EPOCH, ficha.fechaCierre);
    assertFalse(moto.ingresada);
    assertEquals(500, moto.kilometraje);
    assertEquals(FichaState.ENTREGADA, ficha.estado);
    ficha.estado = FichaState.CANCELADA;
    assertThrows(BusinessException.class, () -> servicio.updateFicha(ficha.id, request));
  }

  @Test
  void trabajoQuitadoNoVuelveEnLaFichaPeroQuedaGuardado() {
    Ficha ficha = fichaParaPago("100.00");
    FichaTrabajo quitado = new FichaTrabajo();
    quitado.id = UUID.randomUUID();
    quitado.ficha = ficha;
    quitado.descripcion = "Quitado";
    quitado.estadoTrabajo = TrabajoState.CANCELADO;
    ficha.trabajos.add(quitado);
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);

    var response = api.ficha(ficha.id);

    assertFalse(response.trabajos().stream().anyMatch(t -> t.id().equals(quitado.id)));
    assertEquals(ficha.trabajos.size() - 1, response.trabajos().size());
    assertTrue(ficha.trabajos.contains(quitado));
  }

  @Test
  void noSeEliminaUnaMarcaEnUso() {
    UUID id = UUID.randomUUID();
    MarcaMoto marca = new MarcaMoto();
    when(db.get(MarcaMoto.class, id)).thenReturn(marca);
    when(db.count(anyString(), anyMap())).thenReturn(1L);

    assertThrows(BusinessException.class, () -> api.deleteBrand(id));
    assertNull(marca.deletedAt);
  }

  @Test
  void plazoDesdeEntregaYExcepcionAdministrativa() {
    Ficha ficha = fichaParaPago("100.00");
    ficha.fechaCierre = java.time.Instant.EPOCH;
    assertTrue(ApiService.dentroDelPlazo(ficha, java.time.Instant.now()));
    ficha.estado = FichaState.ENTREGADA;
    assertTrue(ApiService.dentroDelPlazo(ficha, ficha.fechaCierre.minusNanos(1)));
    assertFalse(ApiService.dentroDelPlazo(ficha, ficha.fechaCierre));
    assertFalse(ApiService.dentroDelPlazo(ficha, ficha.fechaCierre.plusNanos(1)));
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    ApiService servicio = spy(api);
    AppUser usuario = new AppUser();
    usuario.rol = rolDeSistema("OTRO");
    doReturn(usuario).when(servicio).actor();
    assertThrows(BusinessException.class, () -> servicio.deleteFicha(ficha.id));
    ficha.fechaCierre = null;
    assertThrows(BusinessException.class, () -> servicio.deleteFicha(ficha.id));
    usuario.rol = rolDeSistema(Permisos.CODIGO_ADMINISTRACION);
    servicio.deleteFicha(ficha.id);
    assertNotNull(ficha.deletedAt);
    assertThrows(BusinessException.class, () -> servicio.deleteFicha(ficha.id));
  }

  @Test
  void sacarDelTallerCancelaLaFichaAbiertaYDejaLaMotoDisponible() {
    Ficha ficha = fichaParaPago("100.00");
    ficha.estado = FichaState.PENDIENTE;
    Motovehiculo moto = ficha.motovehiculo;
    moto.estadoOperativo = MotoState.PENDIENTE;
    when(db.getForUpdate(Motovehiculo.class, moto.id)).thenReturn(moto);
    when(db.one(anyString(), eq(Ficha.class), anyMap())).thenReturn(ficha);

    assertThrows(BusinessException.class, () -> api.sacarMotoDelTaller(moto.id, false));
    assertEquals(FichaState.PENDIENTE, ficha.estado);
    api.sacarMotoDelTaller(moto.id, true);

    assertEquals(FichaState.CANCELADA, ficha.estado);
    assertEquals(MotoState.DISPONIBLE, moto.estadoOperativo);
    assertNull(moto.seccion);
    assertFalse(moto.ingresada);
  }

  @Test
  void eliminarFichaSinConservarPagosLosQuitaYAlRecuperarVuelven() {
    Ficha ficha = fichaParaPago("100.00");
    ficha.estado = FichaState.ENTREGADA;
    Pago activo = pagoDePrueba("40.00");
    Pago anuladoAntes = pagoDePrueba("10.00");
    anuladoAntes.anuladoAt = java.time.Instant.EPOCH;
    ficha.pagos.add(activo);
    ficha.pagos.add(anuladoAntes);
    RepuestoPedido pedido = new RepuestoPedido();
    pedido.id = UUID.randomUUID();
    pedido.total = new BigDecimal("30.00");
    Pago pagoPedido = pagoDePrueba("30.00");
    pedido.pagos.add(pagoPedido);
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    when(db.getForUpdate(Motovehiculo.class, ficha.motovehiculo.id)).thenReturn(ficha.motovehiculo);
    when(db.all(anyString(), eq(RepuestoPedido.class), anyMap())).thenReturn(List.of(pedido));
    ApiService servicio = spy(api);
    AppUser admin = new AppUser();
    admin.rol = rolDeSistema(Permisos.CODIGO_ADMINISTRACION);
    doReturn(admin).when(servicio).actor();

    servicio.deleteFicha(ficha.id, false);
    assertEquals(ficha.deletedAt, activo.anuladoAt);
    assertEquals(ficha.deletedAt, pagoPedido.anuladoAt);
    assertEquals(ficha.deletedAt, pedido.deletedAt);
    assertEquals(PagoState.NO_PAGADO, ficha.estadoPago);

    servicio.restoreFicha(ficha.id);
    assertNull(activo.anuladoAt);
    assertNull(pagoPedido.anuladoAt);
    assertNull(pedido.deletedAt);
    assertEquals(java.time.Instant.EPOCH, anuladoAntes.anuladoAt);
    assertEquals(PagoState.PARCIAL, ficha.estadoPago);
  }

  @Test
  void eliminarFichaConservandoPagosNoLosToca() {
    Ficha ficha = fichaParaPago("100.00");
    ficha.estado = FichaState.ENTREGADA;
    ficha.fechaCierre = java.time.Instant.now().plusSeconds(60);
    Pago activo = pagoDePrueba("40.00");
    ficha.pagos.add(activo);
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);

    api.deleteFicha(ficha.id);

    assertNotNull(ficha.deletedAt);
    assertNull(activo.anuladoAt);
    verify(db, never()).all(anyString(), eq(RepuestoPedido.class), anyMap());
  }

  private Pago pagoDePrueba(String monto) {
    Pago pago = new Pago();
    pago.id = UUID.randomUUID();
    pago.monto = new BigDecimal(monto);
    return pago;
  }

  @Test
  void eliminarFichaAbiertaLiberaLaMotoYPermiteRecuperarla() {
    Ficha ficha = fichaParaPago("100.00");
    ficha.estado = FichaState.PENDIENTE;
    Motovehiculo moto = ficha.motovehiculo;
    moto.estadoOperativo = MotoState.PENDIENTE;
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    when(db.getForUpdate(Motovehiculo.class, moto.id)).thenReturn(moto);
    ApiService servicio = spy(api);
    AppUser admin = new AppUser();
    admin.rol = rolDeSistema(Permisos.CODIGO_ADMINISTRACION);
    doReturn(admin).when(servicio).actor();

    servicio.deleteFicha(ficha.id);
    assertEquals(MotoState.DISPONIBLE, moto.estadoOperativo);
    assertNull(moto.seccion);
    assertFalse(moto.ingresada);

    servicio.restoreFicha(ficha.id);
    assertNull(ficha.deletedAt);
    assertEquals(MotoSection.TALLER, moto.seccion);
    assertTrue(moto.ingresada);
    assertEquals(MotoState.PENDIENTE, moto.estadoOperativo);
  }

  @Test
  void partialMotoConfigPreservesServiceObservationsWhenOmitted() throws Exception {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId); moto.serviceObservaciones = "Revisar correa";
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    ApiDtos.MotoConfigServiceRequest request = new ObjectMapper().readValue(
        "{\"kmServicePeriodo\":6000}", ApiDtos.MotoConfigServiceRequest.class);

    ApiDtos.MotorcycleResponse response = api.updateMotoConfig(motoId, request);

    assertEquals(6000, moto.kmServicePeriodo);
    assertEquals("Revisar correa", moto.serviceObservaciones);
    assertEquals("Revisar correa", response.serviceObservaciones());
  }

  @Test
  void partialMotoConfigClearsServiceObservationsWhenNullIsExplicit() throws Exception {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId); moto.serviceObservaciones = "Revisar correa";
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    ApiDtos.MotoConfigServiceRequest request = new ObjectMapper().readValue(
        "{\"serviceObservaciones\":null}", ApiDtos.MotoConfigServiceRequest.class);

    ApiDtos.MotorcycleResponse response = api.updateMotoConfig(motoId, request);

    assertNull(moto.serviceObservaciones);
    assertNull(response.serviceObservaciones());
  }

  @Test
  void ownersRejectMissingMotorcycleBeforeQueryingHistory() {
    UUID motoId = UUID.randomUUID();
    when(db.get(Motovehiculo.class, motoId)).thenThrow(new NotFoundException("Motovehículo inexistente"));

    assertThrows(NotFoundException.class, () -> api.owners(motoId));

    verify(db).get(Motovehiculo.class, motoId);
    verify(db, never()).all(contains("PropietarioMoto"), eq(PropietarioMoto.class), anyMap());
  }

  @Test
  void servicesRejectMissingMotorcycleBeforeQueryingHistory() {
    UUID motoId = UUID.randomUUID();
    when(db.get(Motovehiculo.class, motoId)).thenThrow(new NotFoundException("Motovehículo inexistente"));

    assertThrows(NotFoundException.class, () -> api.services(motoId));

    verify(db).get(Motovehiculo.class, motoId);
    verify(db, never()).all(contains("ServiceMoto"), eq(ServiceMoto.class), anyMap());
  }

  @Test
  void editingLatestServiceUpdatesMotorcycleLastServiceAndOdometer() {
    UUID motoId = UUID.randomUUID(), serviceId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId); moto.kmUltimoService = 15000; moto.fechaUltimoService = LocalDate.of(2026, 5, 10); moto.kilometraje = 15000;
    ServiceMoto editing = service(serviceId, moto, 15000, LocalDate.of(2026, 5, 10));
    ServiceMoto older = service(UUID.randomUUID(), moto, 10000, LocalDate.of(2025, 5, 10));
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.get(ServiceMoto.class, serviceId)).thenReturn(editing);
    when(db.all(contains("ServiceMoto"), eq(ServiceMoto.class), anyMap())).thenReturn(List.of(older));

    ApiDtos.ServiceResponse response = api.updateService(motoId, serviceId, new ApiDtos.ServiceUpdateRequest(16000, LocalDate.of(2026, 5, 10), "Cambio de aceite"));

    assertEquals(16000, response.kilometraje());
    assertEquals("Cambio de aceite", response.observaciones());
    assertEquals(16000, moto.kmUltimoService);
    assertEquals(16000, moto.kilometraje);
  }

  @Test
  void editingServiceRejectsServiceFromAnotherMotorcycle() {
    UUID motoId = UUID.randomUUID(), serviceId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId);
    ServiceMoto foreign = service(serviceId, moto(UUID.randomUUID()), 9000, LocalDate.of(2026, 1, 5));
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.get(ServiceMoto.class, serviceId)).thenReturn(foreign);

    assertThrows(BusinessException.class, () -> api.updateService(motoId, serviceId, new ApiDtos.ServiceUpdateRequest(9500, LocalDate.of(2026, 1, 5), null)));

    verify(db, never()).all(contains("ServiceMoto"), eq(ServiceMoto.class), anyMap());
  }

  @Test
  void manualNextServiceDateOverridesCalculatedDateInNextServices() throws Exception {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId);
    moto.fechaUltimoService = LocalDate.of(2026, 1, 10); moto.mesesServicePeriodo = 6; moto.kmServicePeriodo = 5000; moto.kilometraje = 1000;
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.all(contains("Motovehiculo"), eq(Motovehiculo.class), anyMap())).thenReturn(List.of(moto));
    ApiDtos.MotoConfigServiceRequest request = new ObjectMapper().findAndRegisterModules()
        .readValue("{\"proximoServiceFecha\":\"2026-09-30\"}", ApiDtos.MotoConfigServiceRequest.class);

    api.updateMotoConfig(motoId, request);

    assertEquals(LocalDate.of(2026, 9, 30), moto.proximoServiceFecha);
    assertEquals(LocalDate.of(2026, 9, 30), api.nextServices().get(0).proximaFecha());
  }

  @Test
  void nextServiceIsDueFromTheSameDay() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId);
    moto.proximoServiceFecha = LocalDate.now(java.time.ZoneId.of("America/Argentina/Buenos_Aires"));
    when(db.all(contains("Motovehiculo"), eq(Motovehiculo.class), anyMap())).thenReturn(List.of(moto));

    assertEquals(true, api.nextServices().get(0).atrasadoFecha());
  }

  @Test
  void pedidoConDolaresSeCobraEnDosCuentasSinConvertir() {
    RepuestoPedido pedido = repuestoParaPago("500.00");
    RepuestoPedidoItem pesos = new RepuestoPedidoItem(); pesos.id = UUID.randomUUID(); pesos.pedido = pedido; pesos.tipo = RepuestoCategoria.REPUESTO; pesos.subtotal = new BigDecimal("400.00"); pesos.subtotalVenta = new BigDecimal("500.00");
    RepuestoPedidoItem dolares = new RepuestoPedidoItem(); dolares.id = UUID.randomUUID(); dolares.pedido = pedido; dolares.tipo = RepuestoCategoria.REPUESTO; dolares.moneda = "USD"; dolares.subtotal = new BigDecimal("10.00"); dolares.subtotalVenta = new BigDecimal("12.00");
    pedido.items.add(pesos); pedido.items.add(dolares); pedido.totalUsd = new BigDecimal("12.00");
    when(db.getForUpdate(RepuestoPedido.class, pedido.id)).thenReturn(pedido);
    when(db.get(RepuestoPedido.class, pedido.id)).thenReturn(pedido);

    api.registrarRepuestoPago(pedido.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("500.00"), null, null));
    assertEquals(PagoState.PARCIAL, pedido.estadoPago);
    assertThrows(BusinessException.class, () -> api.registrarRepuestoPago(pedido.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("12.01"), null, null, "usd-de-mas", "USD")));
    api.registrarRepuestoPago(pedido.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("12.00"), null, null, "usd-1", "USD"));

    ApiDtos.RepuestoResponse response = api.repuesto(pedido.id);
    assertEquals(PagoState.PAGADO, pedido.estadoPago);
    assertEquals(new BigDecimal("400.00"), response.totalCosto());
    assertEquals(new BigDecimal("10.00"), response.totalCostoUsd());
    assertEquals(new BigDecimal("0.00"), response.saldoPendienteUsd());
  }

  private static Rol rolDeSistema(String codigo) {
    Rol rol = new Rol();
    rol.id = UUID.randomUUID(); rol.codigo = codigo; rol.nombre = codigo; rol.sistema = true;
    rol.permisos.addAll(Permisos.TODOS);
    return rol;
  }

  private static ServiceMoto service(UUID id, Motovehiculo moto, int kilometraje, LocalDate fecha) {
    ServiceMoto s = new ServiceMoto();
    s.id = id; s.motovehiculo = moto; s.kilometraje = kilometraje; s.fecha = fecha;
    return s;
  }

  @Test
  void fichaRequiresTheCurrentMotorcycleOwner() {
    UUID clienteId = UUID.randomUUID(), motoId = UUID.randomUUID();
    Cliente cliente = cliente(clienteId); Motovehiculo moto = moto(motoId);
    PropietarioMoto owner = new PropietarioMoto(); owner.cliente = cliente(UUID.randomUUID()); owner.motovehiculo = moto;
    when(db.get(Cliente.class, clienteId)).thenReturn(cliente);
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(owner);

    assertThrows(BusinessException.class, () -> api.createFicha(ficha(clienteId, motoId)));
  }

  @Test
  void intakeAssignsTheMotorcycleToOneSection() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId); moto.ingresada = false; moto.seccion = null; moto.estadoOperativo = MotoState.DISPONIBLE;
    PropietarioMoto owner = new PropietarioMoto(); owner.motovehiculo = moto; owner.cliente = cliente(UUID.randomUUID());
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(owner);

    ApiDtos.MotorcycleResponse response = api.ingresarMoto(motoId, new ApiDtos.IntakeRequest("VENTA"));

    assertTrue(moto.ingresada);
    assertEquals(MotoSection.VENTA, moto.seccion);
    assertEquals(MotoState.EN_VENTA.label(), response.estado());
  }

  @Test
  void deliveryRequiresAFinishedFicha() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId);
    Cliente c = cliente(UUID.randomUUID());
    Ficha ficha = new Ficha(); ficha.id = UUID.randomUUID(); ficha.numero = "F-1"; ficha.motovehiculo = moto; ficha.cliente = c; ficha.estado = FichaState.EN_PROCESO;
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);

    assertThrows(BusinessException.class, () -> api.entregarFicha(ficha.id));
  }

  @Test
  void deliveringAnUnpaidFinishedFichaReleasesTheMotorcycle() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId); moto.estadoOperativo = MotoState.TERMINADA;
    Cliente c = cliente(UUID.randomUUID());
    Ficha ficha = new Ficha(); ficha.id = UUID.randomUUID(); ficha.numero = "F-1"; ficha.motovehiculo = moto; ficha.cliente = c; ficha.estado = FichaState.TERMINADA; ficha.estadoPago = PagoState.NO_PAGADO; ficha.total = BigDecimal.valueOf(100);
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);

    var inicio = java.time.Instant.now();
    api.entregarFicha(ficha.id);
    var entrega = ficha.fechaCierre.minus(java.time.Duration.ofDays(15));
    assertFalse(entrega.isBefore(inicio));
    assertFalse(entrega.isAfter(java.time.Instant.now()));

    assertEquals(FichaState.ENTREGADA, ficha.estado);
    assertEquals(PagoState.NO_PAGADO, ficha.estadoPago);
    assertFalse(moto.ingresada);
    assertEquals(MotoState.ENTREGADA, moto.estadoOperativo);
  }

  @Test
  void soldMotorcycleCanReenterTheWorkshop() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId); moto.ingresada = false; moto.estadoOperativo = MotoState.VENDIDA;
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);

    ApiDtos.MotorcycleResponse response = api.ingresarMoto(motoId, new ApiDtos.IntakeRequest("TALLER"));

    assertTrue(moto.ingresada);
    assertEquals(MotoSection.TALLER, moto.seccion);
    assertEquals(MotoState.INGRESADA_TALLER.label(), response.estado());
  }

  @Test
  void soldMotorcycleCanStartANewSaleAfterReentering() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId); moto.ingresada = false; moto.seccion = MotoSection.VENTA; moto.estadoOperativo = MotoState.VENDIDA;
    Cliente seller = cliente(UUID.randomUUID()); seller.nombre = "Nuevo vendedor";
    PropietarioMoto owner = owner(moto, seller);
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(owner);
    when(db.nextVal("ficha_venta_numero_seq")).thenReturn(2L);
    when(db.all(contains("from VentaChecklistPlantilla"), eq(VentaChecklistPlantilla.class), anyMap())).thenReturn(List.of());

    ApiDtos.MotorcycleResponse response = api.ingresarMoto(motoId, new ApiDtos.IntakeRequest("VENTA"));

    assertTrue(moto.ingresada);
    assertEquals(MotoSection.VENTA, moto.seccion);
    assertEquals(MotoState.EN_VENTA.label(), response.estado());
    verify(db).persist(isA(VentaFicha.class));
  }

  @Test
  void serviceRejectsFutureDates() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId);
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);

    assertThrows(BusinessException.class, () -> api.addService(motoId, new ApiDtos.ServiceRequest(null, 100, LocalDate.now().plusDays(1), null)));
  }

  @Test
  void serviceOfTodayRejectsFewerKilometresThanTheMotorcycle() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId);
    moto.kilometraje = 5000;
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);

    BusinessException error = assertThrows(BusinessException.class, () -> api.addService(motoId, new ApiDtos.ServiceRequest(null, 10, null, null)));

    assertTrue(error.getMessage().contains("5000"));
    verify(db, org.mockito.Mockito.never()).persist(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void cancellingFichaKeepsTheMotorcycleInTheWorkshop() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId);
    Cliente c = cliente(UUID.randomUUID());
    Ficha ficha = new Ficha(); ficha.id = UUID.randomUUID(); ficha.numero = "F-1"; ficha.motovehiculo = moto; ficha.cliente = c; ficha.estado = FichaState.EN_PROCESO;
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);

    api.fichaState(ficha.id, new ApiDtos.StateRequest("Cancelada"));

    assertTrue(moto.ingresada);
    assertEquals(MotoState.INGRESADA_TALLER, moto.estadoOperativo);
  }

  @Test
  void onlyOrdersInProgressBlockRemovingTheMotorcycle() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId);
    when(db.getForUpdate(Motovehiculo.class, motoId)).thenReturn(moto);

    api.sacarMotoDelTaller(motoId, true);

    var query = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(db, atLeastOnce()).count(query.capture(), anyMap());
    assertTrue(query.getAllValues().stream().anyMatch(q -> q.contains("from RepuestoPedido r") && q.contains("r.estado = com.avianto.back.RepuestoPedidoState.EN_CURSO")));
  }

  @Test
  void savingAFichaSomeoneElseChangedIsRejectedWithoutTouchingIt() {
    Ficha ficha = fichaParaPago("100.00");
    String abierta = ApiService.revisionContenido(ficha);
    FichaTrabajo agregado = new FichaTrabajo(); agregado.ficha = ficha; agregado.descripcion = "Agregado por otra persona"; agregado.estadoTrabajo = TrabajoState.PENDIENTE;
    ficha.trabajos.add(agregado);
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    var request = new ApiDtos.FichaRequest(ficha.cliente.id, ficha.motovehiculo.id, null, null, null, null, null, BigDecimal.ZERO, false, List.of(), abierta);

    BusinessException error = assertThrows(BusinessException.class, () -> api.updateFicha(ficha.id, request));

    assertEquals("FICHA_MODIFICADA", error.code);
    assertEquals(TrabajoState.PENDIENTE, agregado.estadoTrabajo);
  }

  @Test
  void fichaStateAuditCapturesEntityAndStateTransition() {
    UUID motoId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId);
    Cliente c = cliente(UUID.randomUUID());
    Ficha ficha = new Ficha(); ficha.id = UUID.randomUUID(); ficha.numero = "F-1"; ficha.motovehiculo = moto; ficha.cliente = c; ficha.estado = FichaState.PENDIENTE;
    FichaTrabajo trabajo = new FichaTrabajo(); trabajo.ficha = ficha; trabajo.estadoTrabajo = TrabajoState.PENDIENTE; ficha.trabajos.add(trabajo);
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);

    api.fichaState(ficha.id, new ApiDtos.StateRequest("En proceso"));

    var audit = org.mockito.ArgumentCaptor.forClass(Auditoria.class);
    verify(db).persist(audit.capture());
    assertEquals("Ficha", audit.getValue().entidad);
    assertEquals(ficha.id, audit.getValue().entidadId);
    assertEquals("Pendiente", audit.getValue().antes);
    assertEquals("En proceso", audit.getValue().despues);
  }

  @Test
  void photoIdempotencyReturnsTheExistingPhotoWithoutPersistingADuplicate() {
    Ficha ficha = fichaParaPago("100.00"); ficha.fechaCierre = java.time.Instant.now().plusSeconds(600);
    byte[] webp = new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};
    FichaFoto existing = new FichaFoto(); existing.id = UUID.randomUUID(); existing.ficha = ficha; existing.filename = "photo.webp"; existing.contentType = "image/webp"; existing.content = webp;
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);
    when(db.one(contains("idempotencyKey"), eq(FichaFoto.class), anyMap())).thenReturn(existing);

    ApiDtos.PhotoResponse response = api.createPhoto(ficha.id, new ApiDtos.PhotoRequest("photo.jpg", "image/webp", Base64.getEncoder().encodeToString(webp), "photo-1"));

    assertEquals(existing.id, response.id());
    verify(db, never()).persist(isA(FichaFoto.class));
  }

  @Test
  void completingTheLastWorkKeepsTheFichaInProcessUntilReviewIsSent() {
    Motovehiculo moto = moto(UUID.randomUUID()); moto.estadoOperativo = MotoState.EN_PROCESO;
    Cliente cliente = cliente(UUID.randomUUID());
    Ficha ficha = new Ficha(); ficha.id = UUID.randomUUID(); ficha.numero = "F-1"; ficha.motovehiculo = moto; ficha.cliente = cliente; ficha.estado = FichaState.EN_PROCESO;
    FichaTrabajo trabajo = new FichaTrabajo(); trabajo.id = UUID.randomUUID(); trabajo.ficha = ficha; trabajo.descripcion = "Cambio de aceite"; ficha.trabajos.add(trabajo);
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);

    api.trabajoState(ficha.id, trabajo.id, new ApiDtos.StateRequest("Realizado"));

    assertEquals(FichaState.EN_PROCESO, ficha.estado);
    assertEquals(MotoState.EN_PROCESO, moto.estadoOperativo);
    api.fichaState(ficha.id, new ApiDtos.StateRequest("En revisión"));
    assertEquals(FichaState.REVISION, ficha.estado);
    assertEquals(MotoState.REVISION, moto.estadoOperativo);
  }

  @Test
  void reviewCannotStartUntilEveryWorkIsFinalized() {
    Motovehiculo moto = moto(UUID.randomUUID()); moto.estadoOperativo = MotoState.EN_PROCESO;
    Cliente cliente = cliente(UUID.randomUUID());
    Ficha ficha = new Ficha(); ficha.id = UUID.randomUUID(); ficha.numero = "F-1"; ficha.motovehiculo = moto; ficha.cliente = cliente; ficha.estado = FichaState.EN_PROCESO;
    FichaTrabajo trabajo = new FichaTrabajo(); trabajo.id = UUID.randomUUID(); trabajo.ficha = ficha; trabajo.descripcion = "Frenos"; ficha.trabajos.add(trabajo);
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);

    BusinessException error = assertThrows(BusinessException.class, () -> api.fichaState(ficha.id, new ApiDtos.StateRequest("En revisión")));
    assertEquals(422, error.status);
    assertEquals("Completá todos los trabajos pendientes antes de enviar la ficha a revisión", error.getMessage());
    assertEquals(FichaState.EN_PROCESO, ficha.estado);
    assertEquals(MotoState.EN_PROCESO, moto.estadoOperativo);
  }

  @Test
  void fichaPaymentAccumulatesExactAmountsAndExposesBalance() {
    Ficha ficha = fichaParaPago("500000.00");
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);

    ApiDtos.PagoResponse first = api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("200000.00"), LocalDate.now().minusDays(1), "Transferencia"));
    ApiDtos.PagoResponse second = api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("300000.00"), LocalDate.now(), "Efectivo"));
    ApiDtos.FichaResponse response = api.ficha(ficha.id);

    assertEquals(new BigDecimal("200000.00"), first.monto());
    assertEquals("Transferencia", first.medioPago());
    assertEquals(new BigDecimal("300000.00"), second.monto());
    assertEquals(PagoState.PAGADO, ficha.estadoPago);
    assertEquals(new BigDecimal("500000.00"), response.montoCobrado());
    assertEquals(BigDecimal.ZERO.setScale(2), response.saldoPendiente());
  }

  @Test
  void fichaPaymentRejectsExcessAndAnnullingItRestoresTheBalance() {
    Ficha ficha = fichaParaPago("500000.00");
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);

    ApiDtos.PagoResponse payment = api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("200000.00"), null, null));
    assertThrows(BusinessException.class, () -> api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("300000.01"), null, null)));
    ApiDtos.PagoResponse annulled = api.anularFichaPago(ficha.id, payment.id());
    ApiDtos.FichaResponse response = api.ficha(ficha.id);

    assertTrue(annulled.anulado());
    assertEquals(PagoState.NO_PAGADO, ficha.estadoPago);
    assertEquals(BigDecimal.ZERO.setScale(2), response.montoCobrado());
    assertEquals(new BigDecimal("500000.00"), response.saldoPendiente());
  }

  @Test
  void repuestoPaymentUsesItsOwnExactBalance() {
    RepuestoPedido pedido = repuestoParaPago("500000.00");
    when(db.getForUpdate(RepuestoPedido.class, pedido.id)).thenReturn(pedido);
    when(db.get(RepuestoPedido.class, pedido.id)).thenReturn(pedido);

    api.registrarRepuestoPago(pedido.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("200000.00"), LocalDate.now(), "Mercado Pago"));
    ApiDtos.RepuestoResponse response = api.repuesto(pedido.id);

    assertEquals(PagoState.PARCIAL, pedido.estadoPago);
    assertEquals(new BigDecimal("200000.00"), response.montoCobrado());
    assertEquals(new BigDecimal("300000.00"), response.saldoPendiente());
  }

  @Test
  void paymentIdempotencyReturnsTheExistingPaymentWithoutPersistingAnotherOne() {
    Ficha ficha = fichaParaPago("500000.00");
    Pago existing = new Pago(); existing.id = UUID.randomUUID(); existing.ficha = ficha; existing.monto = new BigDecimal("200.00"); existing.fecha = LocalDate.now();
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    when(db.one(contains("idempotencyKey"), eq(Pago.class), anyMap())).thenReturn(existing);

    ApiDtos.PagoResponse response = api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("200.00"), existing.fecha, null, "payment-1"));

    assertEquals(existing.id, response.id());
    verify(db, never()).persist(isA(Pago.class));
  }

  @Test
  void paymentIdempotencyRejectsTheSameKeyWithAnotherCurrency() {
    Ficha ficha = fichaParaPago("500.00");
    Pago existing = new Pago(); existing.id = UUID.randomUUID(); existing.ficha = ficha; existing.monto = new BigDecimal("200.00"); existing.fecha = LocalDate.now();
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    when(db.one(contains("idempotencyKey"), eq(Pago.class), anyMap())).thenReturn(existing);

    assertThrows(BusinessException.class, () -> api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("200.00"), existing.fecha, null, "payment-1", "USD")));
    verify(db, never()).persist(isA(Pago.class));
  }

  @Test
  void elDescuentoGlobalYElIvaSeRepartenEntreLasDosCuentas() throws Exception {
    Ficha ficha = new Ficha();
    FichaTrabajo pesos = new FichaTrabajo(); pesos.subtotal = new BigDecimal("25000.00");
    FichaTrabajo dolares = new FichaTrabajo(); dolares.monedaOrigen = "USD"; dolares.precioOrigen = new BigDecimal("100.00"); dolares.descuentoOrigen = BigDecimal.ZERO; dolares.subtotal = new BigDecimal("100000.00");
    ficha.trabajos.add(pesos);
    ficha.trabajos.add(dolares);
    ficha.descuentoGlobal = new BigDecimal("10000.00");
    ficha.iva = true;
    var recalc = ApiService.class.getDeclaredMethod("recalc", Ficha.class);
    recalc.setAccessible(true);

    recalc.invoke(api, ficha);

    assertEquals(new BigDecimal("27830.00"), ficha.total);
    assertEquals(new BigDecimal("111.32"), ficha.totalUsd);
  }

  @Test
  void paymentIdempotencyRejectsReuseAcrossDocuments() {
    Pago existing = new Pago(); existing.id = UUID.randomUUID(); existing.ficha = fichaParaPago("500.00");
    when(db.getForUpdate(eq(RepuestoPedido.class), any(UUID.class))).thenReturn(repuestoParaPago("500.00"));
    when(db.one(contains("idempotencyKey"), eq(Pago.class), anyMap())).thenReturn(existing);

    assertThrows(BusinessException.class, () -> api.registrarRepuestoPago(UUID.randomUUID(), new ApiDtos.PagoRegistroRequest(new BigDecimal("100.00"), null, null, "payment-1")));
    verify(db, never()).persist(isA(Pago.class));
  }

  @Test
  void paidFichaCannotBeCancelledAndPaymentsCannotUseFutureDates() {
    Ficha ficha = fichaParaPago("100.00"); ficha.estado = FichaState.EN_PROCESO;
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);

    api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("50.00"), null, null));

    assertThrows(BusinessException.class, () -> api.fichaState(ficha.id, new ApiDtos.StateRequest("Cancelada")));
    assertThrows(BusinessException.class, () -> api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(BigDecimal.ZERO, null, null)));
    assertThrows(BusinessException.class, () -> api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("10.00"), LocalDate.now().plusDays(1), null)));
  }

  @Test
  void paymentStatusIsPartialAfterOneOfSeveralReceipts() {
    Ficha ficha = fichaParaPago("500000.00");
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    when(db.get(Ficha.class, ficha.id)).thenReturn(ficha);

    api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("200000.00"), null, "Débito"));
    ApiDtos.FichaResponse response = api.ficha(ficha.id);

    assertEquals(PagoState.PARCIAL, ficha.estadoPago);
    assertEquals("Parcial", response.estadoPago());
  }

  @Test
  void lastActiveAdminCannotBeDeleted() {
    AppUser admin = new AppUser(); admin.rol = rolDeSistema(Permisos.CODIGO_ADMINISTRACION); admin.activo = true;
    when(db.get(AppUser.class, admin.id)).thenReturn(admin);
    when(db.count(anyString(), anyMap())).thenReturn(1L);

    assertThrows(BusinessException.class, () -> api.deleteUser(admin.id));
  }

  @Test
  void motorcycleOwnerFilterUsesCurrentPeriod() {
    UUID motoId = UUID.randomUUID(), clientId = UUID.randomUUID();
    api.motorcycles(null, clientId, null, null, null, false, 0, 10, "patente", "ASC");
    verify(db).list(contains("fechaHasta is null"), eq(Object.class), anyMap(), eq(0), eq(10));
  }

  @Test
  void motorcycleStateFilterDoesNotReadFichaHistory() {
    api.motorcycles(null, null, null, "En proceso", null, false, 0, 10, "patente", "ASC");
    verify(db, never()).all(contains("from Ficha"), eq(Ficha.class), anyMap());
    verify(db).list(contains("e.estadoOperativo=:state"), eq(Object.class), anyMap(), eq(0), eq(10));
  }

  @Test
  void resetScriptIsExplicitAndDoesNotCascade() throws Exception {
    String script = java.nio.file.Files.readString(java.nio.file.Path.of("ops/reset-operational-data.sh"));
    assertTrue(script.contains("RESET_OPERATIONAL_DATA=YES"));
    assertTrue(script.contains("DELETE FROM pago;"));
    assertFalse(script.toUpperCase(Locale.ROOT).contains("CASCADE"));
  }

  @Test
  void ownershipMigrationUsesHalfOpenPeriodsForSameDaySales() throws Exception {
    String migration = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V22__venta_transferencia_cancelable.sql"));
    assertTrue(migration.contains("daterange(fecha_desde, COALESCE(fecha_hasta, 'infinity'::date), '[)')"));
    assertTrue(migration.contains("SET fecha_hasta = fecha_hasta + 1"));
  }

  @Test
  void transferIntegrityMigrationUsesCanonicalWorkflowState() throws Exception {
    String migration = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V24__transferencia_integridad_canonica.sql"));
    assertTrue(migration.contains("ALTER COLUMN fecha_transferencia DROP NOT NULL"));
    assertTrue(migration.contains("TRANSFERENCIA_EN_PROCESO"));
    assertFalse(migration.contains("TRANSFERENCIA_EN_CURSO"));
  }

  @Test
  void saleReentryMigrationKeepsOnlyOneActiveSalePerMotorcycle() throws Exception {
    String migration = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V25__venta_reingreso_moto.sql"));
    assertTrue(migration.contains("DROP INDEX IF EXISTS ux_ficha_venta_motovehiculo_activa"));
    assertTrue(migration.contains("finalizada_at IS NULL"));
  }

  @Test
  void fichaCannotBeOpenedWhenTheMotorcycleAlreadyHasOne() {
    UUID clienteId = UUID.randomUUID(), motoId = UUID.randomUUID();
    Cliente cliente = cliente(clienteId); Motovehiculo moto = moto(motoId);
    PropietarioMoto owner = new PropietarioMoto(); owner.cliente = cliente; owner.motovehiculo = moto;
    when(db.get(Cliente.class, clienteId)).thenReturn(cliente);
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(owner);
    when(db.count(contains("from Ficha"), anyMap())).thenReturn(1L);

    assertThrows(BusinessException.class, () -> api.createFicha(ficha(clienteId, motoId)));
  }

  @Test
  void fichaRequiresAtLeastOneWork() {
    UUID clienteId = UUID.randomUUID(), motoId = UUID.randomUUID();
    Cliente cliente = cliente(clienteId); Motovehiculo moto = moto(motoId);
    PropietarioMoto owner = new PropietarioMoto(); owner.cliente = cliente; owner.motovehiculo = moto;
    when(db.get(Cliente.class, clienteId)).thenReturn(cliente);
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(owner);
    when(db.count(contains("from Ficha"), anyMap())).thenReturn(0L);

    assertThrows(BusinessException.class, () -> api.createFicha(ficha(clienteId, motoId)));
  }

  @Test
  void fichaWithHigherMileageUpdatesTheMotorcycleCurrentMileage() {
    UUID clienteId = UUID.randomUUID(), motoId = UUID.randomUUID();
    Cliente cliente = cliente(clienteId); Motovehiculo moto = moto(motoId); moto.kilometraje = 1000;
    PropietarioMoto owner = owner(moto, cliente);
    when(db.get(Cliente.class, clienteId)).thenReturn(cliente);
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(owner);
    when(db.count(contains("from Ficha"), anyMap())).thenReturn(0L);

    ApiDtos.FichaResponse response = api.createFicha(fichaConKilometraje(clienteId, motoId, 1500));

    assertEquals(1500, response.kilometrajeIngreso());
    assertEquals(1500, moto.kilometraje);
  }

  @Test
  void fichaWithEqualMileageKeepsTheMotorcycleCurrentMileage() {
    UUID clienteId = UUID.randomUUID(), motoId = UUID.randomUUID();
    Cliente cliente = cliente(clienteId); Motovehiculo moto = moto(motoId); moto.kilometraje = 1000;
    PropietarioMoto owner = owner(moto, cliente);
    when(db.get(Cliente.class, clienteId)).thenReturn(cliente);
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(owner);
    when(db.count(contains("from Ficha"), anyMap())).thenReturn(0L);

    ApiDtos.FichaResponse response = api.createFicha(fichaConKilometraje(clienteId, motoId, 1000));

    assertEquals(1000, response.kilometrajeIngreso());
    assertEquals(1000, moto.kilometraje);
  }

  @Test
  void fichaWithLowerMileageIsRejected() {
    UUID clienteId = UUID.randomUUID(), motoId = UUID.randomUUID();
    Cliente cliente = cliente(clienteId); Motovehiculo moto = moto(motoId); moto.kilometraje = 1000;
    PropietarioMoto owner = owner(moto, cliente);
    when(db.get(Cliente.class, clienteId)).thenReturn(cliente);
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(owner);

    BusinessException error = assertThrows(BusinessException.class, () -> api.createFicha(fichaConKilometraje(clienteId, motoId, 999)));

    assertEquals(422, error.status);
    assertEquals("El kilometraje de ingreso no puede ser menor al kilometraje actual", error.getMessage());
    assertEquals(1000, moto.kilometraje);
    verify(db, never()).persist(isA(Ficha.class));
  }

  @Test
  void fichaSummaryOnlyReturnsLinkedRepuestoOrders() {
    UUID fichaId = UUID.randomUUID();
    Ficha ficha = new Ficha(); ficha.id = fichaId;
    Motovehiculo moto = moto(UUID.randomUUID());
    Cliente cliente = cliente(UUID.randomUUID());
    RepuestoPedido pedido = new RepuestoPedido(); pedido.id = UUID.randomUUID(); pedido.numero = "R-1"; pedido.ficha = ficha; pedido.motovehiculo = moto; pedido.cliente = cliente;
    when(db.get(Ficha.class, fichaId)).thenReturn(ficha);
    when(db.all(contains("e.ficha.id=:ficha"), eq(RepuestoPedido.class), anyMap())).thenReturn(List.of(pedido));

    List<ApiDtos.RepuestoResponse> response = api.repuestosFicha(fichaId);

    assertEquals(1, response.size());
    assertEquals(fichaId, response.getFirst().fichaId());
    verify(db).all(contains("e.ficha.id=:ficha"), eq(RepuestoPedido.class), anyMap());
  }

  @Test
  void advancingAPedidoMovesEveryItemAndCompletesItWhenDelivered() {
    Motovehiculo moto = moto(UUID.randomUUID());
    Cliente cliente = cliente(UUID.randomUUID());
    RepuestoPedido pedido = new RepuestoPedido(); pedido.id = UUID.randomUUID(); pedido.numero = "R-1"; pedido.motovehiculo = moto; pedido.cliente = cliente; pedido.total = BigDecimal.valueOf(100);
    for (int i = 0; i < 2; i++) {
      RepuestoPedidoItem item = new RepuestoPedidoItem(); item.id = UUID.randomUUID(); item.pedido = pedido; item.descripcion = "Ítem " + i; item.tipo = RepuestoCategoria.REPUESTO; item.subtotal = BigDecimal.valueOf(50); item.subtotalVenta = BigDecimal.valueOf(50); item.estado = RepuestoItemState.RECIBIDO;
      pedido.items.add(item);
    }
    when(db.get(RepuestoPedido.class, pedido.id)).thenReturn(pedido);

    api.repuestoItemsEstado(pedido.id, new ApiDtos.StateRequest("Entregado"));

    assertTrue(pedido.items.stream().allMatch(item -> item.estado == RepuestoItemState.ENTREGADO));
    assertEquals(RepuestoPedidoState.COMPLETADO, pedido.estado);
  }

  @Test
  void cancellingARepuestoItemRecalculatesThePedidoTotal() {
    Motovehiculo moto = moto(UUID.randomUUID());
    Cliente cliente = cliente(UUID.randomUUID());
    RepuestoPedido pedido = new RepuestoPedido(); pedido.id = UUID.randomUUID(); pedido.numero = "R-1"; pedido.motovehiculo = moto; pedido.cliente = cliente; pedido.total = BigDecimal.valueOf(150);
    RepuestoPedidoItem retained = new RepuestoPedidoItem(); retained.id = UUID.randomUUID(); retained.pedido = pedido; retained.descripcion = "Aceite"; retained.tipo = RepuestoCategoria.REPUESTO; retained.subtotal = BigDecimal.valueOf(100); retained.subtotalVenta = BigDecimal.valueOf(100); retained.estado = RepuestoItemState.PEDIDO;
    RepuestoPedidoItem cancelled = new RepuestoPedidoItem(); cancelled.id = UUID.randomUUID(); cancelled.pedido = pedido; cancelled.descripcion = "Filtro"; cancelled.tipo = RepuestoCategoria.REPUESTO; cancelled.subtotal = BigDecimal.valueOf(50); cancelled.subtotalVenta = BigDecimal.valueOf(50); cancelled.estado = RepuestoItemState.PEDIDO;
    pedido.items.add(retained); pedido.items.add(cancelled);
    when(db.get(RepuestoPedido.class, pedido.id)).thenReturn(pedido);

    ApiDtos.RepuestoResponse response = api.repuestoItemEstado(pedido.id, cancelled.id, new ApiDtos.StateRequest("Cancelado"));

    assertEquals(RepuestoItemState.CANCELADO, cancelled.estado);
    assertEquals(new BigDecimal("100.00"), pedido.total);
    assertEquals(new BigDecimal("100.00"), response.totalVenta());
  }

  @Test
  void fichaTrabajoPersistsTheExactPercentageWhileRoundingTheCurrencyDiscount() throws Exception {
    var copyTrabajo = ApiService.class.getDeclaredMethod("copyTrabajo", FichaTrabajo.class, ApiDtos.FichaTrabajoRequest.class, boolean.class);
    copyTrabajo.setAccessible(true);

    FichaTrabajo ars = new FichaTrabajo();
    copyTrabajo.invoke(api, ars, new ApiDtos.FichaTrabajoRequest(
        "Trabajo ARS", new BigDecimal("0.35"), BigDecimal.ZERO, "Pendiente", null,
        null, "ARS", null, null, null, null, null, new BigDecimal("10.00")), false);
    assertEquals(new BigDecimal("10.00"), ars.descuentoPorcentaje);
    assertEquals(new BigDecimal("0.04"), ars.descuento);
    assertEquals(new BigDecimal("0.31"), ars.subtotal);

    FichaTrabajo usd = new FichaTrabajo();
    copyTrabajo.invoke(api, usd, new ApiDtos.FichaTrabajoRequest(
        "Trabajo USD", new BigDecimal("114750.00"), BigDecimal.ZERO, "Pendiente", null,
        null, "USD", new BigDecimal("85.00"), BigDecimal.ZERO, new BigDecimal("1350.00"),
        "BLUE", java.time.Instant.parse("2026-11-30T12:00:00Z"), new BigDecimal("12.50")), false);
    assertEquals(new BigDecimal("12.50"), usd.descuentoPorcentaje);
    assertEquals(new BigDecimal("10.63"), usd.descuentoOrigen);
    assertEquals(new BigDecimal("14350.50"), usd.descuento);
    assertEquals(new BigDecimal("100399.50"), usd.subtotal);

    Ficha ficha = new Ficha();
    ficha.trabajos.add(ars);
    ficha.trabajos.add(usd);
    FichaTrabajo cancelled = new FichaTrabajo();
    cancelled.estadoTrabajo = TrabajoState.CANCELADO;
    cancelled.subtotal = new BigDecimal("200000.00");
    ficha.trabajos.add(cancelled);
    ficha.descuentoGlobal = new BigDecimal("5000.00");
    ficha.iva = true;
    var recalc = ApiService.class.getDeclaredMethod("recalc", Ficha.class);
    recalc.setAccessible(true);
    recalc.invoke(api, ficha);
    assertEquals(new BigDecimal("0.36"), ficha.total);
    assertEquals(new BigDecimal("85.51"), ficha.totalUsd);
    ficha.cobroEnPesos = true;
    recalc.invoke(api, ficha);
    assertEquals(new BigDecimal("115433.77"), ficha.total);
    assertEquals(new BigDecimal("0.00"), ficha.totalUsd);
  }

  @Test
  void cadaMonedaSeCobraContraSuPropioSaldo() {
    Ficha ficha = fichaParaPago("100.00");
    ficha.totalUsd = new BigDecimal("50.00");
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);
    ApiService servicio = spy(api);
    doReturn(new AppUser()).when(servicio).actor();

    assertThrows(BusinessException.class, () -> servicio.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("60.00"), null, null, null, "USD")));
    assertEquals("USD", servicio.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("50.00"), null, null, null, "USD")).moneda());
    assertEquals(PagoState.PARCIAL, ficha.estadoPago);
    servicio.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("100.00"), null, null));
    assertEquals(PagoState.PAGADO, ficha.estadoPago);
  }

  @Test
  void unaFichaQueSeCobraEnPesosNoAceptaDolares() {
    Ficha ficha = fichaParaPago("100.00");
    ficha.cobroEnPesos = true;
    when(db.getForUpdate(Ficha.class, ficha.id)).thenReturn(ficha);

    assertThrows(BusinessException.class, () -> api.registrarFichaPago(ficha.id, new ApiDtos.PagoRegistroRequest(new BigDecimal("10.00"), null, null, null, "USD")));
  }

  @Test
  void fichaPdfSeparatesPesoAndDollarTotals() throws Exception {
    UUID fichaId = UUID.randomUUID();
    Motovehiculo moto = moto(UUID.randomUUID()); moto.patente = "AA123AA"; moto.modelo = "Wave";
    Ficha ficha = new Ficha(); ficha.id = fichaId; ficha.numero = "F-2"; ficha.cliente = cliente(UUID.randomUUID()); ficha.motovehiculo = moto; ficha.fechaIngreso = LocalDate.now(); ficha.total = new BigDecimal("108900.00"); ficha.totalUsd = new BigDecimal("108.90"); ficha.descuentoGlobal = new BigDecimal("20000.00"); ficha.iva = true;
    FichaTrabajo pesos = new FichaTrabajo(); pesos.descripcion = "Service"; pesos.precioAplicado = new BigDecimal("100000.00"); pesos.descuento = BigDecimal.ZERO; pesos.precioOrigen = new BigDecimal("100000.00"); pesos.descuentoOrigen = BigDecimal.ZERO; pesos.subtotal = new BigDecimal("100000.00"); ficha.trabajos.add(pesos);
    FichaTrabajo dolares = new FichaTrabajo(); dolares.descripcion = "Kit importado"; dolares.monedaOrigen = "USD"; dolares.precioAplicado = new BigDecimal("100000.00"); dolares.descuento = BigDecimal.ZERO; dolares.precioOrigen = new BigDecimal("100.00"); dolares.descuentoOrigen = BigDecimal.ZERO; dolares.cotizacionUsd = new BigDecimal("1000"); dolares.referenciaCotizacion = "BLUE"; dolares.subtotal = new BigDecimal("100000.00"); ficha.trabajos.add(dolares);
    when(db.get(Ficha.class, fichaId)).thenReturn(ficha);

    ResponseEntity<byte[]> response = new ApiController(api, mock(AuthService.class), new LoginThrottle()).pdf(fichaId);

    com.lowagie.text.pdf.PdfReader pdf = new com.lowagie.text.pdf.PdfReader(response.getBody());
    var extractor = new com.lowagie.text.pdf.parser.PdfTextExtractor(pdf);
    StringBuilder paginas = new StringBuilder();
    for (int i = 1; i <= pdf.getNumberOfPages(); i++) paginas.append(extractor.getTextFromPage(i)).append('\n');
    String content = paginas.toString();
    assertTrue(content.contains("Total a pagar en pesos"));
    assertTrue(content.contains("$ 108.900,00"));
    assertTrue(content.contains("Total a pagar en dólares (aparte)"));
    assertTrue(content.contains("USD 108,90"));
    assertFalse(content.contains("CONVERTIDO"));
    assertFalse(content.contains("cotización"));
    assertTrue(content.indexOf("En pesos") < content.indexOf("En dólares"));
    assertTrue(content.contains("Total trabajos en dólares"));
  }

  @Test
  void catalogPriceChangeKeepsTheDiscountAmountAndAdjustsItsPercentage() {
    UUID id = UUID.randomUUID();
    TrabajoCatalogo catalogo = new TrabajoCatalogo(); catalogo.id = id; catalogo.descripcion = "Aceite"; catalogo.precioBase = new BigDecimal("1000.00"); catalogo.activo = true;
    Ficha ficha = new Ficha(); ficha.id = UUID.randomUUID(); ficha.numero = "F-1"; ficha.estado = FichaState.PENDIENTE; ficha.descuentoGlobal = BigDecimal.ZERO;
    FichaTrabajo trabajo = new FichaTrabajo(); trabajo.descripcion = "Aceite"; trabajo.precioAplicado = new BigDecimal("1000.00"); trabajo.descuento = new BigDecimal("100.00"); trabajo.descuentoPorcentaje = new BigDecimal("10.00"); trabajo.subtotal = new BigDecimal("900.00"); ficha.trabajos.add(trabajo);
    when(db.getForUpdate(TrabajoCatalogo.class, id)).thenReturn(catalogo);
    when(db.all(contains("from Ficha f"), eq(Ficha.class), anyMap())).thenReturn(List.of(ficha));

    api.updateTrabajoCatalogo(id, new ApiDtos.TrabajoCatalogoRequest("Aceite", new BigDecimal("2000.00"), true, ApiDtos.TrabajoFichaAlcance.FICHAS_VIGENTES));

    assertEquals(new BigDecimal("100.00"), trabajo.descuento);
    assertEquals(new BigDecimal("5.00"), trabajo.descuentoPorcentaje);
    assertEquals(new BigDecimal("1900.00"), trabajo.subtotal);
  }

  @Test
  void fichaPdfIncludesTheLinkedRepuestoSummary() throws Exception {
    UUID fichaId = UUID.randomUUID();
    Motovehiculo moto = moto(UUID.randomUUID()); moto.patente = "AA123AA"; moto.modelo = "Wave";
    Cliente cliente = cliente(UUID.randomUUID());
    Ficha ficha = new Ficha(); ficha.id = fichaId; ficha.numero = "F-1"; ficha.cliente = cliente; ficha.motovehiculo = moto; ficha.fechaIngreso = LocalDate.now(); ficha.total = new BigDecimal("96.80"); ficha.descuentoGlobal = new BigDecimal("10.00"); ficha.iva = true;
    FichaTrabajo trabajo = new FichaTrabajo(); trabajo.descripcion = "Cambio de aceite"; trabajo.precioAplicado = new BigDecimal("100.00"); trabajo.descuento = new BigDecimal("10.00"); trabajo.descuentoPorcentaje = new BigDecimal("10.00"); trabajo.precioOrigen = new BigDecimal("100.00"); trabajo.descuentoOrigen = new BigDecimal("10.00"); trabajo.subtotal = new BigDecimal("90.00"); ficha.trabajos.add(trabajo);
    RepuestoPedido pedido = new RepuestoPedido(); pedido.id = UUID.randomUUID(); pedido.numero = "R-1"; pedido.ficha = ficha; pedido.motovehiculo = moto; pedido.cliente = cliente; pedido.total = BigDecimal.valueOf(50);
    RepuestoPedidoItem item = new RepuestoPedidoItem(); item.descripcion = "Filtro"; item.tipo = RepuestoCategoria.REPUESTO; item.cantidad = BigDecimal.ONE; item.precio = BigDecimal.valueOf(50); item.subtotal = BigDecimal.valueOf(50); item.precioVenta = BigDecimal.valueOf(50); item.subtotalVenta = BigDecimal.valueOf(50); pedido.items.add(item);
    when(db.get(Ficha.class, fichaId)).thenReturn(ficha);
    when(db.all(contains("e.ficha.id=:ficha"), eq(RepuestoPedido.class), anyMap())).thenReturn(List.of(pedido));

    ResponseEntity<byte[]> response = new ApiController(api, mock(AuthService.class), new LoginThrottle()).pdf(fichaId);

    assertEquals("application/pdf", response.getHeaders().getContentType().toString());
    assertTrue(response.getBody() != null && response.getBody().length > 100);
    assertEquals("%PDF", new String(response.getBody(), 0, 4, java.nio.charset.StandardCharsets.ISO_8859_1));
    com.lowagie.text.pdf.PdfReader pdf = new com.lowagie.text.pdf.PdfReader(response.getBody());
    var extractor = new com.lowagie.text.pdf.parser.PdfTextExtractor(pdf);
    StringBuilder paginas = new StringBuilder();
    for (int i = 1; i <= pdf.getNumberOfPages(); i++) paginas.append(extractor.getTextFromPage(i)).append('\n');
    String content = paginas.toString();
    assertTrue(content.contains("R-1"));
    assertTrue(content.contains("Filtro"));
    assertTrue(content.contains("Subtotal trabajos"));
    assertTrue(content.contains("10%"));
    assertTrue(content.contains("Descuento global"));
    assertTrue(content.contains("Base imponible trabajos"));
    assertTrue(content.contains("IVA 21%"));
    assertTrue(content.contains("Total ficha"));
    assertTrue(content.contains("Total repuestos vinculados"));
    assertTrue(content.contains("TOTAL PRESUPUESTO"));
    assertTrue(content.contains("Mecánica integral de motos"));
    var resources = pdf.getPageN(1).getAsDict(com.lowagie.text.pdf.PdfName.RESOURCES);
    var xObjects = resources.getAsDict(com.lowagie.text.pdf.PdfName.XOBJECT);
    assertTrue(xObjects != null && xObjects.size() >= 2, "PDF includes both the logo and the watermark artwork");
    assertEquals(1, pdf.getNumberOfPages());
    pdf.close();
  }

  @Test
  void serviceCannotReferenceAnotherMotorcycleFicha() {
    UUID motoId = UUID.randomUUID(), fichaId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId); Ficha ficha = new Ficha(); ficha.motovehiculo = moto(UUID.randomUUID());
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.get(Ficha.class, fichaId)).thenReturn(ficha);

    assertThrows(BusinessException.class, () -> api.addService(motoId, new ApiDtos.ServiceRequest(fichaId, 100, null, null)));
  }

  @Test
  void deletingCatalogWorkMakesItUnavailableForFutureSuggestions() {
    UUID trabajoId = UUID.randomUUID();
    TrabajoCatalogo trabajo = new TrabajoCatalogo();
    trabajo.id = trabajoId;
    trabajo.activo = true;
    trabajo.descripcion = "Cambio de aceite";
    when(db.get(TrabajoCatalogo.class, trabajoId)).thenReturn(trabajo);

    api.deleteTrabajoCatalogo(trabajoId);

    assertFalse(trabajo.activo);
  }

  @Test
  void directTransferCreationIsBlocked() {
    assertThrows(BusinessException.class, () -> api.createTransfer(new ApiDtos.TransferRequest(UUID.randomUUID(), UUID.randomUUID(), LocalDate.now(), "Venta")));
    verify(db, never()).persist(any(PropietarioMoto.class));
  }

  @Test
  void transferRejectsTheCurrentClientAndFutureDates() {
    UUID motoId = UUID.randomUUID(), clientId = UUID.randomUUID();
    Motovehiculo moto = moto(motoId); Cliente client = cliente(clientId);
    PropietarioMoto current = new PropietarioMoto(); current.motovehiculo = moto; current.cliente = client; current.fechaDesde = LocalDate.now().minusDays(5);
    when(db.get(Motovehiculo.class, motoId)).thenReturn(moto);
    when(db.get(Cliente.class, clientId)).thenReturn(client);
    Cliente futureClient = cliente(UUID.randomUUID());
    when(db.get(eq(Cliente.class), any(UUID.class))).thenReturn(futureClient);
    when(db.get(Cliente.class, clientId)).thenReturn(client);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(current);

    assertThrows(BusinessException.class, () -> api.createTransfer(new ApiDtos.TransferRequest(motoId, clientId, LocalDate.now(), null)));
    assertThrows(BusinessException.class, () -> api.createTransfer(new ApiDtos.TransferRequest(motoId, UUID.randomUUID(), LocalDate.now().plusDays(1), null)));
  }

  @Test
  void directTransferUpdatesAreBlocked() {
    assertThrows(BusinessException.class, () -> api.updateTransfer(UUID.randomUUID(), new ApiDtos.TransferUpdateRequest(UUID.randomUUID(), LocalDate.now(), "Fecha corregida")));
    verify(db, never()).persist(any(PropietarioMoto.class));
  }

  @Test
  void directTransferDeletesAreBlocked() {
    assertThrows(BusinessException.class, () -> api.deleteTransfer(UUID.randomUUID()));
    verify(db, never()).persist(any(PropietarioMoto.class));
  }

  @Test
  void clientAutocompleteSearchesPhoneAndReturnsAllMatchingClients() {
    List<Cliente> clients = new ArrayList<>();
    for (int index = 0; index < 16; index++) {
      Cliente client = cliente(UUID.randomUUID()); client.nombre = "Cliente " + index; client.telefono = "341555" + index; clients.add(client);
    }
    when(db.all(contains("telefono"), eq(Cliente.class), anyMap())).thenReturn(clients);

    List<ApiDtos.AutocompleteResponse> result = api.clientAutocomplete("341");

    assertEquals(16, result.size());
    verify(db).all(contains("lower(coalesce(e.telefono,''))"), eq(Cliente.class), anyMap());
  }

  private static ApiDtos.FichaRequest ficha(UUID clienteId, UUID motoId) {
    return new ApiDtos.FichaRequest(clienteId, motoId, null, null, null, null, null, BigDecimal.ZERO, false, List.of());
  }
  private static ApiDtos.FichaRequest fichaConKilometraje(UUID clienteId, UUID motoId, Integer kilometraje) {
    return new ApiDtos.FichaRequest(clienteId, motoId, null, null, kilometraje, null, null, BigDecimal.ZERO, false,
      List.of(new ApiDtos.FichaTrabajoRequest("Cambio de aceite", BigDecimal.ZERO, BigDecimal.ZERO, null, null)));
  }
  private static Ficha fichaConTrabajos(TrabajoState... estados) {
    Ficha ficha = new Ficha(); ficha.id = UUID.randomUUID(); ficha.numero = "F-1"; ficha.cliente = cliente(UUID.randomUUID()); ficha.motovehiculo = moto(UUID.randomUUID()); ficha.descuentoGlobal = BigDecimal.ZERO;
    for (int index = 0; index < estados.length; index++) {
      FichaTrabajo trabajo = new FichaTrabajo(); trabajo.id = UUID.randomUUID(); trabajo.ficha = ficha; trabajo.descripcion = "Trabajo " + index; trabajo.estadoTrabajo = estados[index];
      ficha.trabajos.add(trabajo);
    }
    return ficha;
  }
  private static Ficha fichaParaPago(String total) { Ficha ficha = fichaConTrabajos(TrabajoState.PENDIENTE); ficha.total = new BigDecimal(total); return ficha; }
  private static RepuestoPedido repuestoParaPago(String total) { RepuestoPedido pedido = new RepuestoPedido(); pedido.id = UUID.randomUUID(); pedido.numero = "R-1"; pedido.motovehiculo = moto(UUID.randomUUID()); pedido.cliente = cliente(UUID.randomUUID()); pedido.total = new BigDecimal(total); return pedido; }
  private static Cliente cliente(UUID id) { Cliente c = new Cliente(); c.id = id; c.nombre = "Cliente"; return c; }
  private static PropietarioMoto owner(Motovehiculo moto, Cliente client) { PropietarioMoto owner = new PropietarioMoto(); owner.motovehiculo = moto; owner.cliente = client; return owner; }
  private static Motovehiculo moto(UUID id) { Motovehiculo m = new Motovehiculo(); m.id = id; m.activo = true; m.seccion = MotoSection.TALLER; m.ingresada = true; m.estadoOperativo = MotoState.INGRESADA_TALLER; m.marca = new MarcaMoto(); m.marca.id = UUID.randomUUID(); m.marca.nombre = "Honda"; return m; }
}
