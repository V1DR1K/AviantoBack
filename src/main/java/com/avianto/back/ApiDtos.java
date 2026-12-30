package com.avianto.back;

import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class ApiDtos {
  private ApiDtos() {}
  public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages, String sortBy, String direction) {}
  public record ClientRequest(@NotBlank String nombre, @NotBlank @Size(max=50) String documento, String telefono, @Email String email, String direccion, String observaciones) {}
  public record ClientResponse(UUID id, String nombre, String documento, String telefono, String email, String direccion, String observaciones, boolean activo, long motos, long fichas, Instant createdAt, Instant updatedAt) {}
  public record ClientCompletionRequest(@Size(max=50) String documento, @Size(max=50) String telefono, @Email @Size(max=254) String email, @Size(max=500) String direccion, @Size(max=2000) String observaciones) {}
  public record ClientCompletionResponse(UUID id, String nombre, String documento, String telefono, String email, String direccion, String observaciones) {}
  public record ExchangeRateResponse(String codigo, String nombre, BigDecimal compra, BigDecimal venta, String fuente, Instant fechaActualizacion) {}
  public record NameRequest(@NotBlank @Size(max=120) String nombre, Boolean activo) {}
  public record NamedResponse(UUID id, String nombre, boolean activo, Instant createdAt, Instant updatedAt) {}
  public record UserRequest(@NotBlank String username, @NotBlank String nombre, @Email String email, @NotNull UUID rolId, Boolean activo, @Size(min=8,max=100) String password) {}
  public record UserResponse(UUID id, String username, String nombre, String email, String rol, UUID rolId, String rolNombre, List<String> permisos, boolean activo, Instant createdAt, Instant updatedAt) {}
  public record RolRequest(@NotBlank @Size(max=80) String nombre, @Size(max=255) String descripcion, @NotNull List<String> permisos) {}
  public record RolResponse(UUID id, String codigo, String nombre, String descripcion, boolean sistema, boolean editable, long usuarios, List<String> permisos, Instant updatedAt) {}
  public record PermisoItemResponse(String codigo, String etiqueta) {}
  public record PermisoModuloResponse(String id, String nombre, List<PermisoItemResponse> permisos) {}
  public record MotorcycleRequest(UUID clienteId, @NotNull UUID marcaId, @NotBlank String modelo, @NotBlank String patente, @Min(1900) @Max(2100) Integer anio, @PositiveOrZero Integer kilometraje, String observaciones) {}
  public record MotorcycleResponse(UUID id, UUID propietarioId, String propietario, UUID marcaId, String marca, String modelo, String patente, Integer anio, Integer kilometraje, String seccion, boolean ingresada, String estado, Integer kmUltimoService, LocalDate fechaUltimoService, LocalDate proximoServiceFecha, Integer kmServicePeriodo, Integer mesesServicePeriodo, String serviceObservaciones, String observaciones, boolean activo, Instant createdAt, Instant updatedAt, Instant imagenActualizadaAt) {}
  public record ProfileRequest(@NotNull UUID marcaId, @NotBlank String modelo, @NotBlank String patente, @Min(1900) @Max(2100) Integer anio, @PositiveOrZero Integer kilometraje, String observaciones, UUID clienteId, String clienteNombre, String clienteDocumento, String clienteTelefono) {}
  public record ProfileResponse(UUID id, UUID propietarioId, String propietario, UUID marcaId, String marca, String modelo, String patente, Integer anio, Integer kilometraje, String seccion, boolean ingresada, String estado, Integer kmUltimoService, LocalDate fechaUltimoService, Integer kmServicePeriodo, Integer mesesServicePeriodo, String serviceObservaciones, String observaciones, boolean activo, Instant createdAt, Instant updatedAt, Instant imagenActualizadaAt) {}
  public record VehicleImageRequest(@Size(max=255) String filename, @NotBlank @Size(max=40) String contentType, @NotBlank String miniaturaBase64, @NotBlank String completaBase64, @NotNull @Positive Integer width, @NotNull @Positive Integer height) {}
  public record VehicleImageResponse(UUID motovehiculoId, String contentType, int width, int height, Instant updatedAt) {}
  public record VehicleImageFile(String contentType, byte[] content, Instant updatedAt) {}
  public record IntakeRequest(@NotBlank String seccion) {}
  public record CircuitChangeRequest(@NotBlank String seccion, @NotBlank @Size(max=500) String motivo) {}
  public static final class MotoConfigServiceRequest {
    @PositiveOrZero private Integer kmServicePeriodo;
    @PositiveOrZero private Integer mesesServicePeriodo;
    private String serviceObservaciones;
    private boolean serviceObservacionesPresent;
    private LocalDate proximoServiceFecha;
    private boolean proximoServiceFechaPresent;

    public MotoConfigServiceRequest() {}
    @JsonSetter("kmServicePeriodo") public void setKmServicePeriodo(Integer value) { kmServicePeriodo = value; }
    @JsonSetter("mesesServicePeriodo") public void setMesesServicePeriodo(Integer value) { mesesServicePeriodo = value; }
    @JsonSetter("serviceObservaciones") public void setServiceObservaciones(String value) { serviceObservaciones = value; serviceObservacionesPresent = true; }
    /** Presente en el JSON (aunque sea null) significa "fijar" o, con null, "volver al cálculo automático". */
    @JsonSetter("proximoServiceFecha") public void setProximoServiceFecha(LocalDate value) { proximoServiceFecha = value; proximoServiceFechaPresent = true; }
    public Integer kmServicePeriodo() { return kmServicePeriodo; }
    public Integer mesesServicePeriodo() { return mesesServicePeriodo; }
    public String serviceObservaciones() { return serviceObservaciones; }
    public boolean serviceObservacionesPresent() { return serviceObservacionesPresent; }
    public LocalDate proximoServiceFecha() { return proximoServiceFecha; }
    public boolean proximoServiceFechaPresent() { return proximoServiceFechaPresent; }
  }
  public record TransferUpdateRequest(@NotNull UUID clienteNuevoId, @NotNull LocalDate fechaTransferencia, String observaciones) {}
  public enum TrabajoFichaAlcance { NO_MODIFICAR, FICHAS_VIGENTES }
  public record TrabajoCatalogoRequest(@NotBlank @Size(max=300) String descripcion, @NotNull @DecimalMin("0.00") BigDecimal precioBase, Boolean activo, TrabajoFichaAlcance alcanceFichas) {
    public TrabajoCatalogoRequest(String descripcion, BigDecimal precioBase, Boolean activo) { this(descripcion, precioBase, activo, null); }
  }
  public record TrabajoCatalogoResponse(UUID id, String descripcion, BigDecimal precioBase, boolean activo, Instant createdAt, Instant updatedAt, long fichasActualizadas, long trabajosActualizados) {
    public TrabajoCatalogoResponse(UUID id, String descripcion, BigDecimal precioBase, boolean activo, Instant createdAt, Instant updatedAt) { this(id, descripcion, precioBase, activo, createdAt, updatedAt, 0, 0); }
  }
  public record TrabajoSugerenciaResponse(String descripcion, long fichas, long usos) {}
  public record FichaTrabajoRequest(@NotBlank String descripcion, @NotNull @DecimalMin("0.00") BigDecimal precioUnitario, @DecimalMin("0.00") BigDecimal descuento, String estadoTrabajo, String observacionTrabajo, UUID id, String monedaOrigen, @DecimalMin("0.00") BigDecimal precioOrigen, @DecimalMin("0.00") BigDecimal descuentoOrigen, @DecimalMin("0.000001") BigDecimal cotizacionUsd, String referenciaCotizacion, Instant fechaCotizacion, @DecimalMin("0.00") @DecimalMax("100.00") @Digits(integer=3,fraction=2) BigDecimal descuentoPorcentaje) {
    public FichaTrabajoRequest(String descripcion, BigDecimal precioUnitario, BigDecimal descuento, String estadoTrabajo, String observacionTrabajo) { this(descripcion, precioUnitario, descuento, estadoTrabajo, observacionTrabajo, null, null, null, null, null, null, null, null); }
    public FichaTrabajoRequest(String descripcion, BigDecimal precioUnitario, BigDecimal descuento, String estadoTrabajo, String observacionTrabajo, UUID id) { this(descripcion, precioUnitario, descuento, estadoTrabajo, observacionTrabajo, id, null, null, null, null, null, null, null); }
  }
  public record FichaTrabajoResponse(UUID id, String descripcion, BigDecimal precioUnitario, BigDecimal descuento, BigDecimal subtotal, String estadoTrabajo, String observacionTrabajo, Instant completadoAt, UUID completadoPor, String monedaOrigen, BigDecimal precioOrigen, BigDecimal descuentoOrigen, BigDecimal cotizacionUsd, String referenciaCotizacion, Instant fechaCotizacion, BigDecimal descuentoPorcentaje) {}
  public record FichaRequest(@NotNull UUID clienteId, @NotNull UUID motoId, LocalDate fechaIngreso, LocalDate fechaEntregaEstimada, @PositiveOrZero Integer kilometrajeIngreso, LocalDate vencimiento, String observaciones, @NotNull @DecimalMin("0.00") BigDecimal descuentoGlobal, boolean iva, @Valid List<FichaTrabajoRequest> trabajos, String revision) {
    public FichaRequest(UUID clienteId, UUID motoId, LocalDate fechaIngreso, LocalDate fechaEntregaEstimada, Integer kilometrajeIngreso, LocalDate vencimiento, String observaciones, BigDecimal descuentoGlobal, boolean iva, List<FichaTrabajoRequest> trabajos) { this(clienteId, motoId, fechaIngreso, fechaEntregaEstimada, kilometrajeIngreso, vencimiento, observaciones, descuentoGlobal, iva, trabajos, null); }
  }
  public record FichaResponse(UUID id, String numero, UUID clienteId, UUID motoId, String cliente, String moto, String patente, LocalDate vencimiento, LocalDate fechaIngreso, LocalDate fechaEntregaEstimada, LocalDate fechaEntregaReal, Integer kilometrajeIngreso, String observaciones, BigDecimal descuentoGlobal, boolean iva, String estado, String estadoPago, BigDecimal total, BigDecimal montoCobrado, BigDecimal saldoPendiente, Instant creadoEn, Instant fechaCierre, List<FichaTrabajoResponse> trabajos, List<PhotoResponse> fotos, boolean eliminada, String revision, BigDecimal totalUsd, BigDecimal montoCobradoUsd, BigDecimal saldoPendienteUsd, boolean cobroEnPesos) {}
  public record StateRequest(@NotBlank String estado) {}
  public record PagoRegistroRequest(@NotNull @DecimalMin(value="0.01") @Digits(integer=12,fraction=2) BigDecimal monto, LocalDate fecha, String medioPago, @Size(max=120) String idempotencyKey, String moneda) {
    public PagoRegistroRequest(BigDecimal monto, LocalDate fecha, String medioPago) { this(monto, fecha, medioPago, null, null); }
    public PagoRegistroRequest(BigDecimal monto, LocalDate fecha, String medioPago, String idempotencyKey) { this(monto, fecha, medioPago, idempotencyKey, null); }
  }
  public record PagoResponse(UUID id, BigDecimal monto, LocalDate fecha, String medioPago, boolean anulado, Instant anuladoAt, String moneda) {}
  public record PhotoRequest(@NotBlank String filename, @NotBlank String contentType, @NotBlank String base64, @Size(max=120) String idempotencyKey) {
    public PhotoRequest(String filename, String contentType, String base64) { this(filename, contentType, base64, null); }
  }
  public record PhotoResponse(UUID id, String filename, String contentType, Instant createdAt, String url) {}
  public record OwnerRequest(@NotNull UUID clienteId, LocalDate fechaDesde, String observaciones) {}
  public record OwnerResponse(UUID id, UUID clienteId, String cliente, LocalDate fechaDesde, LocalDate fechaHasta, boolean actual, String observaciones) {}
  public record TransferRequest(@NotNull UUID motoId, @NotNull UUID clienteNuevoId, @NotNull LocalDate fechaTransferencia, String observaciones) {}
  public record TransferResponse(UUID id, UUID motoId, String patente, String moto, UUID clienteAnteriorId, String clienteAnterior, UUID clienteNuevoId, String clienteNuevo, LocalDate fechaTransferencia, String observaciones, String realizadaPor, Instant createdAt, UUID fichaVentaId, LocalDate citaFecha, LocalTime citaHora, String citaLugar, Instant asistenciaAt, String asistenciaPor, Instant canceladaAt, String canceladaPor, Instant finalizadaAt, String finalizadaPor) {}
  public record VentaChecklistPlantillaRequest(@NotBlank @Size(max=200) String etiqueta, @NotNull @PositiveOrZero Integer orden, @NotNull Boolean obligatorio, Boolean activo, Boolean variable) {}
  public record VentaChecklistPlantillaResponse(UUID id, String etiqueta, int orden, boolean obligatorio, boolean activo, Instant createdAt, Instant updatedAt, boolean variable) {}
  public record VentaChecklistItemRequest(@NotBlank String estado) {}
  public record VentaFichaItemResponse(UUID id, String etiqueta, int orden, boolean obligatorio, String estado, Instant realizadoAt, String realizadoPor, boolean variable) {}
  public record VentaCompradorRequest(@NotNull UUID compradorId) {}
  public record VentaCitaRequest(@NotNull LocalDate fecha, @NotNull LocalTime hora, @NotBlank @Size(max=300) String lugar) {}
  public record VentaTransferenciaResponse(UUID id, LocalDate fechaTransferencia, LocalDate citaFecha, LocalTime citaHora, String citaLugar, Instant asistenciaAt, String asistenciaPor, Instant canceladaAt, String canceladaPor, Instant finalizadaAt, String finalizadaPor, Instant creadaEn) {}
  public record VentaFichaResponse(UUID id, String numero, UUID motoId, String patente, String moto, UUID vendedorId, String vendedor, UUID compradorId, String comprador, String estado, boolean obligatoriosCompletos, Instant finalizadaAt, String finalizadaPor, Instant canceladaAt, String canceladaPor, String canceladaMotivo, List<VentaFichaItemResponse> items, VentaTransferenciaResponse transferencia, Instant creadaEn, Instant actualizadaEn, Instant imagenActualizadaAt) {}
  public record ServiceRequest(UUID fichaId, @NotNull Integer kilometraje, LocalDate fecha, String observaciones) {}
  public record ServiceUpdateRequest(@NotNull Integer kilometraje, LocalDate fecha, String observaciones) {}
  public record ServiceResponse(UUID id, UUID motoId, UUID fichaId, String fichaNumero, Integer kilometraje, LocalDate fecha, String observaciones, String realizadoPor, Instant creadoEn) {}
  public record NextServiceResponse(UUID motoId, String patente, String cliente, String moto, Integer kilometraje, Integer kmUltimoService, LocalDate fechaUltimoService, Integer kmServicePeriodo, Integer mesesServicePeriodo, Integer proximKm, Integer kmFaltan, LocalDate proximaFecha, Long diasFaltan, boolean atrasadoKm, boolean atrasadoFecha, boolean sinReferencia) {}
  public record RepuestoItemRequest(@NotBlank String descripcion, @NotNull RepuestoCategoria tipo, UUID fichaTrabajoId, @NotNull @Positive @Digits(integer=12,fraction=2) BigDecimal cantidad, @NotNull @DecimalMin("0.00") @Digits(integer=12,fraction=2) BigDecimal precio, String estado, String observaciones, UUID id, String moneda) {
    public RepuestoItemRequest(String descripcion, RepuestoCategoria tipo, UUID fichaTrabajoId, BigDecimal cantidad, BigDecimal precio, String estado, String observaciones) { this(descripcion, tipo, fichaTrabajoId, cantidad, precio, estado, observaciones, null, null); }
  }
  public record RepuestoItemResponse(UUID id, UUID fichaTrabajoId, String descripcion, RepuestoCategoria tipo, BigDecimal cantidad, BigDecimal precioCosto, BigDecimal precioVenta, BigDecimal porcentajeGanancia, BigDecimal subtotalCosto, BigDecimal subtotalVenta, String estado, String observaciones, String moneda) {}
  public record RepuestoRequest(@NotNull UUID motoVehiculoId, @NotNull UUID clienteId, UUID fichaId, LocalDate fecha, String proveedor, String observaciones, @NotEmpty List<@Valid RepuestoItemRequest> items) {}
  public record RepuestoResponse(UUID id, String numero, UUID motoId, String patente, UUID clienteId, String cliente, UUID fichaId, LocalDate fecha, String estado, String estadoPago, BigDecimal totalCosto, BigDecimal totalVenta, BigDecimal montoCobrado, BigDecimal saldoPendiente, String proveedor, String observaciones, List<RepuestoItemResponse> items, Instant creadoEn, BigDecimal totalCostoUsd, BigDecimal totalVentaUsd, BigDecimal montoCobradoUsd, BigDecimal saldoPendienteUsd) {}
  public record ControlRequest(@NotBlank @Size(max=200) String nombre, String descripcion, Boolean obligatorio, Integer orden, Boolean activo, List<UUID> categoriaIds) {}
  public record ControlResponse(UUID id, String nombre, String descripcion, boolean obligatorio, int orden, boolean activo, List<NamedResponse> categorias, Instant createdAt, Instant updatedAt) {}
  public static final class RevisionControlRequest {
    private String estado;
    private String observacion;
    private String correccionNecesaria;
    private boolean observacionPresent;
    private boolean correccionNecesariaPresent;

    public RevisionControlRequest() {}
    @JsonSetter("estado") public void setEstado(String value) { estado = value; }
    @JsonSetter("observacion") public void setObservacion(String value) { observacion = value; observacionPresent = true; }
    @JsonSetter("correccionNecesaria") public void setCorreccionNecesaria(String value) { correccionNecesaria = value; correccionNecesariaPresent = true; }
    public String estado() { return estado; }
    public String observacion() { return observacion; }
    public String correccionNecesaria() { return correccionNecesaria; }
    public boolean observacionPresent() { return observacionPresent; }
    public boolean correccionNecesariaPresent() { return correccionNecesariaPresent; }
  }
  public record RevisionControlResponse(UUID id, UUID controlId, String control, String categorias, boolean obligatorio, int orden, String estado, String observacion, String correccionNecesaria, String revisadoPor, Instant revisadoAt) {}
  public record RevisionAprobarRequest(boolean forzada, String observacion, List<UUID> serviceIds) {}
  public record RevisionResponse(UUID id, UUID fichaId, String ficha, String estado, String aprobadoPor, Instant aprobadoAt, boolean forzada, String observacion, List<RevisionControlResponse> controles) {}
  public record AutocompleteResponse(UUID id, String label, String secondary) {}
  public record AuditResponse(UUID id, Instant fecha, String usuario, String modulo, String accion, String descripcion, String entidad, UUID entidadId, String antes, String despues, String motivo, String correlationId) {}
  public record ReportResponse(String etiqueta, BigDecimal valor) {}
  public record BillingMonthResponse(String mes, BigDecimal fichasTotal, BigDecimal repuestosCosto, BigDecimal repuestosVenta, BigDecimal repuestosGanancia, BigDecimal accesoriosCosto, BigDecimal accesoriosVenta, BigDecimal accesoriosGanancia, BigDecimal pedidosSinFichaVenta, BigDecimal pedidosSinFichaCosto, BigDecimal fichasTotalUsd, BigDecimal repuestosCostoUsd, BigDecimal repuestosVentaUsd, BigDecimal accesoriosCostoUsd, BigDecimal accesoriosVentaUsd, BigDecimal pedidosSinFichaVentaUsd, BigDecimal pedidosSinFichaCostoUsd) {}
  public record DashboardOrderResponse(UUID id, String numero, String cliente, String moto, String estado, BigDecimal total, Instant createdAt, BigDecimal totalUsd) {}
  public record DashboardResponse(LocalDate fechaDesde, LocalDate fechaHasta, long fichas, List<DashboardOrderResponse> recientes) {}
  public record TallerMotoResponse(UUID motoId, String patente, String moto, String cliente, Integer kilometraje, UUID fichaId, String fichaNumero, String estado, LocalDate fechaIngreso, Instant imagenActualizadaAt, Integer anio) {}
  public record TallerEstadoResponse(String estado, List<TallerMotoResponse> motos) {}
  public record TallerResponse(List<TallerEstadoResponse> estados) {}
  public record DashboardFichaResponse(UUID id, String numero, String cliente, String moto, String patente, String estado, BigDecimal total, LocalDate fechaIngreso, UUID motoId, Instant imagenActualizadaAt, Integer anio, BigDecimal totalUsd) {}
  public record DashboardFichaEstadoResponse(String estado, List<DashboardFichaResponse> fichas) {}
  public record DashboardFichasResponse(List<DashboardFichaEstadoResponse> estados) {}
  public record VentaMotoResponse(UUID motoId, String patente, String moto, String cliente, Integer kilometraje, String estado, LocalDate fechaIngreso, Instant imagenActualizadaAt, Integer anio) {}
  public record VentaEstadoResponse(String estado, List<VentaMotoResponse> motos) {}
  public record VentaResponse(List<VentaEstadoResponse> estados) {}
  public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
  public record RefreshRequest(@NotBlank String refreshToken) {}
  public record SessionResponse(String accessToken, String refreshToken, UserResponse user) {}
}
