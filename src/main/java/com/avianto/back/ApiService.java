package com.avianto.back;

import static com.avianto.back.ApiDtos.*;
import jakarta.persistence.Tuple;
import jakarta.transaction.Transactional;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.MDC;

@Service
@Transactional
public class ApiService {
  private final DataRepository db; private final PasswordEncoder encoder; private final ExchangeRateService exchangeRateService;
  public ApiService(DataRepository db, PasswordEncoder encoder, ExchangeRateService exchangeRateService) { this.db = db; this.encoder = encoder; this.exchangeRateService = exchangeRateService; }

  private Map<String,Object> p() { return new HashMap<>(); }
  private UUID actorId() { try { return UUID.fromString(SecurityContextHolder.getContext().getAuthentication().getName()); } catch(Exception e) { return null; } }
  AppUser actor() { UUID id = actorId(); return id == null ? null : db.get(AppUser.class, id); }
  void audit(String module, String action, String text) { audit(module, action, null, null, null, null, null, text); }
  void audit(String module, String action, String entity, UUID entityId, String before, String after, String reason, String text) {
    Auditoria a = new Auditoria(); a.usuario = actor(); a.modulo = module; a.accion = action; a.descripcion = text; a.entidad = entity; a.entidadId = entityId; a.antes = before; a.despues = after; a.motivo = reason; a.correlationId = MDC.get("correlationId"); db.persist(a);
  }
  private void activoOnly(BaseEntity e) { if (e instanceof Cliente x) x.activo = false; if (e instanceof Motovehiculo x) x.activo = false; if (e instanceof ControlRevision x) x.activo = false; if (e instanceof MarcaMoto x) x.activo = false; if (e instanceof Categoria x) x.activo = false; if (e instanceof AppUser x) x.activo = false; if (e instanceof TrabajoCatalogo x) x.activo = false; if (e instanceof VentaChecklistPlantilla x) x.activo = false; }
  private void deleted(BaseEntity e) { activoOnly(e); e.deletedAt = Instant.now(); e.deletedBy = actorId(); }
  private String active(boolean includeDeleted) { return includeDeleted ? "" : " and e.deletedAt is null"; }
  private String dirOf(String dir) { return "DESC".equalsIgnoreCase(dir) ? "DESC" : "ASC"; }
  private String sortable(String requested, Set<String> allowed, String fallback) { return allowed.contains(requested) ? requested : fallback; }
  private static BigDecimal money(BigDecimal value) { return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP); }
  static BigDecimal discountFromPercentage(BigDecimal price, BigDecimal percentage) {
    return money(money(price).multiply(percentage).divide(new BigDecimal("100"), 8, RoundingMode.HALF_UP));
  }
  static BigDecimal percentageFromDiscount(BigDecimal price, BigDecimal discount) {
    if (price == null || price.signum() <= 0 || discount == null || discount.signum() <= 0) return new BigDecimal("0.00");
    return discount.multiply(new BigDecimal("100")).divide(price, 2, RoundingMode.HALF_UP).min(new BigDecimal("100.00"));
  }
  private static final BigDecimal GANANCIA_REPUESTOS_PCT = new BigDecimal("20");
  private static BigDecimal precioVenta(BigDecimal costo, BigDecimal porcentaje) { return money(costo.multiply(BigDecimal.ONE.add(porcentaje.movePointLeft(2)))); }
  private static void fijarPrecios(RepuestoPedidoItem i) {
    i.subtotal = money(i.cantidad.multiply(i.precio));
    i.precioVenta = precioVenta(i.precio, i.porcentajeGanancia);
    i.subtotalVenta = money(i.cantidad.multiply(i.precioVenta));
  }
  private static String blank(String value) { return value == null || value.isBlank() ? null : value.trim(); }
  private static String plateKey(String value) { return value == null ? "" : value.replaceAll("[^A-Za-z0-9]", "").toUpperCase(); }
  private static final ZoneId ARGENTINA = ZoneId.of("America/Argentina/Buenos_Aires");
  private static LocalDate today() { return LocalDate.now(ARGENTINA); }
  private static void touch(Motovehiculo moto) { moto.updatedAt = Instant.now(); }

  private <T> PageResponse<T> page(String from, String where, String countFrom, Map<String,Object> ps, int pageId, int size, String sort, String dir, Function<Object,T> mapper) {
    if (pageId < 0 || !(size == 10 || size == 20 || size == 50 || size == 100)) throw new BusinessException(400, "Paginación inválida");
    String order = " order by e." + sort + " " + dirOf(dir);
    List<T> content = db.list("select e " + from + where + order, Object.class, ps, pageId, size).stream().map(mapper).toList();
    long total = db.count("select count(e) " + countFrom + where, ps);
    return new PageResponse<>(content, pageId, size, total, (int) Math.ceil(total / (double) size), sort, dirOf(dir));
  }

  // ---------- Clientes ----------
  public PageResponse<ClientResponse> clients(String q, Boolean activo, boolean deleted, int page, int size, String sort, String dir) {
    Map<String,Object> ps = p();
    String w = " where 1=1" + active(deleted);
    if (q != null && !q.isBlank()) { w += " and (" + SearchNormalizer.jpql("e.nombre") + " like :q or " + SearchNormalizer.jpql("coalesce(e.documento,'')") + " like :q)"; ps.put("q", SearchNormalizer.likePattern(q)); }
    if (activo != null) { w += " and e.activo=:a"; ps.put("a", activo); }
    return page("from Cliente e", w, "from Cliente e", ps, page, size, sortable(sort, Set.of("nombre", "createdAt", "updatedAt"), "nombre"), dir, x -> client((Cliente) x));
  }
  public ClientResponse client(UUID id) { return client(db.get(Cliente.class, id)); }
  public ClientCompletionResponse clientCompletion(UUID id) { Cliente e = db.get(Cliente.class, id); if (e.deletedAt != null) throw new BusinessException(409, "El cliente está eliminado"); return clientCompletion(e); }
  public ClientCompletionResponse completeClientData(UUID id, ClientCompletionRequest request) {
    Cliente e = db.get(Cliente.class, id);
    if (e.deletedAt != null) throw new BusinessException(409, "El cliente está eliminado");
    String documento = blank(request.documento());
    if (documento != null) {
      if (db.count("select count(e) from Cliente e where e.deletedAt is null and lower(e.documento)=:doc and e.id<>:id", Map.of("doc", documento.toLowerCase(Locale.ROOT), "id", e.id)) > 0) throw new BusinessException(409, "Ya existe un cliente con ese DNI");
      e.documento = documento;
    }
    if (request.telefono() != null) e.telefono = blank(request.telefono());
    if (request.email() != null) e.email = blank(request.email());
    if (request.direccion() != null) e.direccion = blank(request.direccion());
    if (request.observaciones() != null) e.observaciones = blank(request.observaciones());
    audit("Clientes", "COMPLETAR DATOS", "Cliente", e.id, null, null, null, "clienteId=" + e.id + "; campos de contacto actualizados");
    return clientCompletion(e);
  }
  private ClientCompletionResponse clientCompletion(Cliente e) { return new ClientCompletionResponse(e.id, e.nombre, e.documento, e.telefono, e.email, e.direccion, e.observaciones); }
  public List<ExchangeRateResponse> exchangeRates() { return exchangeRateService.currentRates(); }
  public ClientResponse createClient(ClientRequest r) { Cliente e = new Cliente(); copy(r, e); db.persist(e); audit("Clientes", "CREAR", e.nombre); return client(e); }
  public ClientResponse updateClient(UUID id, ClientRequest r) { Cliente e = db.get(Cliente.class, id); copy(r, e); audit("Clientes", "EDITAR", e.nombre); return client(e); }
  public void deleteClient(UUID id) {
    Cliente e = db.get(Cliente.class, id);
    if (e.deletedAt != null) throw new BusinessException(409, "El cliente ya está eliminado");
    List<String> registros = registrosDelCliente(id);
    if (!registros.isEmpty()) throw new BusinessException(409, "No se puede eliminar: el cliente tiene " + String.join(", ", registros));
    deleted(e); audit("Clientes", "ELIMINAR", e.nombre);
  }
  // Un cliente solo se elimina si no figura en ningún registro vigente, actual o histórico. Lo eliminado no cuenta.
  private List<String> registrosDelCliente(UUID id) {
    Map<String,Object> ps = Map.of("id", id);
    Map<String,String> consultas = new LinkedHashMap<>();
    consultas.put("motos a su nombre o en su historial", "select count(p) from PropietarioMoto p where p.cliente.id=:id and p.deletedAt is null and p.motovehiculo.deletedAt is null");
    consultas.put("fichas", "select count(f) from Ficha f where f.cliente.id=:id and f.deletedAt is null");
    consultas.put("pedidos de repuestos", "select count(r) from RepuestoPedido r where r.cliente.id=:id and r.deletedAt is null");
    consultas.put("ventas", "select count(v) from VentaFicha v left join v.comprador c where (v.vendedor.id=:id or c.id=:id) and v.deletedAt is null");
    consultas.put("transferencias", "select count(t) from TransferenciaMoto t where (t.clienteAnterior.id=:id or t.clienteNuevo.id=:id) and t.deletedAt is null");
    return consultas.entrySet().stream().filter(consulta -> db.count(consulta.getValue(), ps) > 0).map(Map.Entry::getKey).toList();
  }
  private void copy(ClientRequest r, Cliente e) {
    String documento = r.documento().trim();
    if (db.count("select count(e) from Cliente e where e.deletedAt is null and lower(e.documento)=:doc and e.id<>:id", Map.of("doc", documento.toLowerCase(), "id", e.id)) > 0) throw new BusinessException(409, "Ya existe un cliente con ese DNI");
    e.nombre = r.nombre().trim(); e.documento = documento; e.telefono = blank(r.telefono()); e.email = blank(r.email()); e.direccion = blank(r.direccion()); e.observaciones = blank(r.observaciones()); }
  private ClientResponse client(Cliente e) {
    long motos = db.count("select count(distinct p.motovehiculo.id) from PropietarioMoto p where p.cliente.id=:id and p.fechaHasta is null and p.deletedAt is null", Map.of("id", e.id));
    long fichas = db.count("select count(o) from Ficha o where o.cliente.id=:id and o.deletedAt is null", Map.of("id", e.id));
    return new ClientResponse(e.id, e.nombre, e.documento, e.telefono, e.email, e.direccion, e.observaciones, e.activo, motos, fichas, e.createdAt, e.updatedAt);
  }
  public List<AutocompleteResponse> clientAutocomplete(String q) {
    return db.all("select e from Cliente e where e.deletedAt is null and e.activo=true and (" + SearchNormalizer.jpql("e.nombre") + " like :q or " + SearchNormalizer.jpql("coalesce(e.documento,'')") + " like :q or " + SearchNormalizer.jpql("coalesce(e.telefono,'')") + " like :q) order by e.nombre", Cliente.class, Map.of("q", SearchNormalizer.likePattern(q))).stream().map(e -> new AutocompleteResponse(e.id, e.nombre, e.documento == null ? e.telefono : e.documento)).toList();
  }

  // ---------- Motovehículos (propietario por historia, estado derivado de ficha activa) ----------
  public PageResponse<MotorcycleResponse> motorcycles(String q, UUID clientId, UUID brandId, String estado, Boolean activo, boolean deleted, int page, int size, String sort, String dir) {
    Map<String,Object> ps = p();
    String w = " where 1=1" + active(deleted);
    if (q != null && !q.isBlank()) { w += " and (" + SearchNormalizer.jpql("e.modelo") + " like :q or " + SearchNormalizer.jpql("e.patente") + " like :q)"; ps.put("q", SearchNormalizer.likePattern(q)); }
    if (clientId != null) { w += " and e.id in (select o.motovehiculo.id from PropietarioMoto o where o.cliente.id=:c and o.fechaHasta is null and o.deletedAt is null)"; ps.put("c", clientId); }
    if (brandId != null) { w += " and e.marca.id=:brand"; ps.put("brand", brandId); }
    if (estado != null && !estado.isBlank()) {
      if (estado.equalsIgnoreCase("En taller") || estado.equalsIgnoreCase("REPARACION")) w += " and e.seccion = com.avianto.back.MotoSection.TALLER and e.ingresada = true";
      else {
        MotoState state = motoStateFilter(estado);
        w += " and e.estadoOperativo=:state"; ps.put("state", state);
      }
    }
    if (activo != null) { w += " and e.activo=:activo"; ps.put("activo", activo); }
    return page("from Motovehiculo e join e.marca", w, "from Motovehiculo e", ps, page, size, sortable(sort, Set.of("modelo", "patente", "kilometraje", "createdAt", "updatedAt"), "patente"), dir, x -> moto((Motovehiculo) x));
  }
  public MotorcycleResponse moto(UUID id) { return moto(db.get(Motovehiculo.class, id)); }
  public PageResponse<ProfileResponse> profiles(String q, String dominio, String motoQuery, String clienteQuery, String estado, int page, int size, String sort, String dir) {
    if (page < 0 || !(size == 10 || size == 20 || size == 50 || size == 100)) throw new BusinessException(400, "Paginación inválida");
    String query = SearchNormalizer.normalize(q);
    String queryPlate = plateKey(q);
    String domain = plateKey(dominio);
    String vehicle = SearchNormalizer.normalize(motoQuery);
    String client = SearchNormalizer.normalize(clienteQuery);
    List<ProfileResponse> all = db.all("select e from Motovehiculo e join e.marca where e.deletedAt is null and e.activo=true order by e.patente", Motovehiculo.class, Map.of()).stream()
      .map(this::profile)
      .filter(item -> query.isBlank() || (!queryPlate.isBlank() && plateKey(item.patente()).contains(queryPlate)) || SearchNormalizer.normalize(item.modelo()).contains(query) || (item.propietario() != null && SearchNormalizer.normalize(item.propietario()).contains(query)))
      .filter(item -> domain.isBlank() || plateKey(item.patente()).contains(domain))
      .filter(item -> vehicle.isBlank() || SearchNormalizer.normalize(item.marca() + " " + item.modelo()).contains(vehicle))
      .filter(item -> client.isBlank() || (item.propietario() != null && SearchNormalizer.normalize(item.propietario()).contains(client)))
      .filter(item -> estado == null || estado.isBlank() || item.estado().equalsIgnoreCase(estado))
      .toList();
    String selectedSort = sortable(sort, Set.of("patente", "modelo", "estado", "createdAt", "updatedAt"), "patente");
    Comparator<ProfileResponse> comparator = switch (selectedSort) {
      case "modelo" -> Comparator.comparing(ProfileResponse::modelo, String.CASE_INSENSITIVE_ORDER);
      case "estado" -> Comparator.comparing(ProfileResponse::estado, String.CASE_INSENSITIVE_ORDER);
      case "createdAt" -> Comparator.comparing(ProfileResponse::createdAt);
      case "updatedAt" -> Comparator.comparing(ProfileResponse::updatedAt);
      default -> Comparator.comparing(ProfileResponse::patente, String.CASE_INSENSITIVE_ORDER);
    };
    if ("DESC".equalsIgnoreCase(dir)) comparator = comparator.reversed();
    all = all.stream().sorted(comparator).toList();
    int from = Math.min(page * size, all.size());
    int to = Math.min(from + size, all.size());
    return new PageResponse<>(all.subList(from, to), page, size, all.size(), (int) Math.ceil(all.size() / (double) size), selectedSort, dirOf(dir));
  }
  public ProfileResponse profile(UUID id) { return profile(db.get(Motovehiculo.class, id)); }
  public ProfileResponse createProfile(ProfileRequest r) {
    if (r.clienteId() != null && (blank(r.clienteNombre()) != null || blank(r.clienteDocumento()) != null || blank(r.clienteTelefono()) != null)) throw new BusinessException(400, "Elegí un cliente existente o cargá uno nuevo");
    ClientResponse client;
    if (r.clienteId() != null) {
      Cliente existing = db.get(Cliente.class, r.clienteId());
      if (!existing.activo || existing.deletedAt != null) throw new BusinessException(409, "Cliente inactivo");
      client = client(existing);
    } else {
      if (blank(r.clienteNombre()) == null || blank(r.clienteDocumento()) == null) throw new BusinessException(400, "Ingresá el nombre y el DNI del cliente");
      client = createClient(new ClientRequest(r.clienteNombre(), r.clienteDocumento(), r.clienteTelefono(), null, null, null));
    }
    MotorcycleResponse moto = createMotorcycle(new MotorcycleRequest(client.id(), r.marcaId(), r.modelo(), r.patente(), r.anio(), r.kilometraje(), r.observaciones()));
    audit("Perfiles", "CREAR", moto.patente());
    return profile(db.get(Motovehiculo.class, moto.id()));
  }
  public MotorcycleResponse createMotorcycle(MotorcycleRequest r) {
    Motovehiculo e = new Motovehiculo(); e.estadoOperativo = MotoState.DISPONIBLE; e.ingresada = false; e.seccion = null; copy(r, e); db.persist(e);
    if (r.clienteId() != null) assignInitialOwner(e.id, r.clienteId());
    audit("Motovehículos", "CREAR", e.patente); return moto(e);
  }
  public MotorcycleResponse updateMotorcycle(UUID id, MotorcycleRequest r) { Motovehiculo e = db.get(Motovehiculo.class, id); if (e.deletedAt != null) throw new BusinessException(409, "La moto está eliminada"); copy(r, e); touch(e); if (r.clienteId() != null) corregirPropietario(e, r.clienteId()); audit("Motovehículos", "EDITAR", e.patente); return moto(e); }
  public MotorcycleResponse ingresarMoto(UUID id, IntakeRequest r) {
    Motovehiculo e = db.get(Motovehiculo.class, id);
    if (!e.activo || e.deletedAt != null) throw new BusinessException(409, "La moto está inactiva");
    if (e.ingresada) throw new BusinessException(409, "La moto ya está ingresada en " + (e.seccion == null ? "el taller" : e.seccion.label()));
    if (e.estadoOperativo == null) throw new BusinessException(409, "La moto tiene un estado inválido");
    if (e.estadoOperativo != MotoState.DISPONIBLE && e.estadoOperativo != MotoState.ENTREGADA && e.estadoOperativo != MotoState.VENDIDA) throw new BusinessException(409, "La moto no está disponible para ingreso");
    MotoSection section = MotoSection.of(r.seccion());
    if (section == MotoSection.VENTA) crearFichaVenta(e);
    e.seccion = section;
    e.ingresada = true;
    e.estadoOperativo = section == MotoSection.TALLER ? MotoState.INGRESADA_TALLER : MotoState.EN_VENTA;
    audit("Motovehículos", "INGRESAR", e.patente + " -> " + section.label());
    return moto(e);
  }
  public MotorcycleResponse sacarMotoDelTaller(UUID id, boolean puedeCancelarFicha) {
    Motovehiculo e = db.getForUpdate(Motovehiculo.class, id);
    if (!e.activo || e.deletedAt != null) throw new BusinessException(409, "La moto está inactiva");
    if (e.seccion != MotoSection.TALLER || !e.ingresada || !sePuedeSacarDelTaller(e.estadoOperativo)) throw new BusinessException(409, "Solo se puede sacar del Taller una moto ingresada que todavía no esté terminada");
    String estadoAnterior = e.estadoOperativo.label();
    Ficha abierta = db.one("select f from Ficha f where f.motovehiculo.id=:moto and f.deletedAt is null and f.estado not in (com.avianto.back.FichaState.ENTREGADA, com.avianto.back.FichaState.CANCELADA)", Ficha.class, Map.of("moto", id));
    if (abierta != null) {
      if (!puedeCancelarFicha) throw new BusinessException(403, "La moto tiene una ficha abierta y no tenés permiso para cancelarla");
      if (abierta.estado == FichaState.TERMINADA) throw new BusinessException(409, "La ficha está terminada: entregá la moto en lugar de sacarla del Taller");
      assertSinCobros(abierta.pagos, "La ficha tiene pagos registrados. Anulalos antes de sacar la moto del Taller");
      String estadoFicha = abierta.estado.label();
      abierta.estado = FichaState.CANCELADA;
      audit("Fichas", "ESTADO", "Ficha", abierta.id, estadoFicha, abierta.estado.label(), "Moto sacada del Taller sin atender", abierta.numero + " -> " + abierta.estado.label());
    }
    assertNoOpenWorkshopRecords(e.id);
    liberarDelTaller(e);
    audit("Motovehículos", "ANULAR INGRESO", "Motovehiculo", e.id, estadoAnterior, "Disponible", "Moto sacada del Taller sin atender", e.patente + " · " + estadoAnterior + " -> Disponible");
    return moto(e);
  }
  private boolean sePuedeSacarDelTaller(MotoState estado) { return estado == MotoState.INGRESADA_TALLER || estado == MotoState.PENDIENTE || estado == MotoState.EN_PROCESO || estado == MotoState.REVISION; }
  private void liberarDelTaller(Motovehiculo moto) {
    moto.seccion = null;
    moto.ingresada = false;
    moto.estadoOperativo = MotoState.DISPONIBLE;
    touch(moto);
  }
  public MotorcycleResponse cambiarCircuito(UUID id, CircuitChangeRequest r) {
    if (r.motivo() == null || r.motivo().isBlank()) throw new BusinessException(400, "El motivo del cambio de circuito es obligatorio");
    Motovehiculo moto = db.getForUpdate(Motovehiculo.class, id);
    MotoSection destino = MotoSection.of(r.seccion());
    MotoSection origen = moto.seccion;
    if (origen == null) throw new BusinessException(409, "La moto no tiene un circuito asignado; debe ingresarse desde el flujo de ingreso");
    if (origen == destino) throw new BusinessException(409, "La moto ya está en el circuito seleccionado");
    assertNoOpenWorkshopRecords(moto.id);
    if (destino == MotoSection.VENTA) {
      if (moto.estadoOperativo != MotoState.DISPONIBLE && moto.estadoOperativo != MotoState.ENTREGADA && moto.estadoOperativo != MotoState.INGRESADA_TALLER && moto.estadoOperativo != MotoState.VENDIDA) throw new BusinessException(409, "La moto no puede pasar a Ventas desde su estado actual");
      crearFichaVenta(moto);
      moto.seccion = MotoSection.VENTA;
      moto.ingresada = true;
      moto.estadoOperativo = MotoState.EN_VENTA;
    } else {
      VentaFicha venta = ventaActiva(moto.id);
      if (venta != null) {
        if (moto.estadoOperativo == MotoState.TRANSFERENCIA_EN_PROCESO || (venta.transferencia != null && venta.transferencia.canceladaAt == null)) throw new BusinessException(409, "Cancelá la transferencia de venta antes de devolver la moto a Taller");
        venta.canceladaAt = Instant.now(); venta.canceladaPor = actor(); venta.canceladaMotivo = r.motivo().trim();
        audit("VENTAS", "CANCELAR FICHA", venta.numero + " · " + venta.canceladaMotivo);
      }
      moto.seccion = MotoSection.TALLER;
      moto.ingresada = true;
      moto.estadoOperativo = MotoState.INGRESADA_TALLER;
    }
    touch(moto);
    audit("Motovehículos", "CAMBIAR CIRCUITO", "Motovehiculo", moto.id, origen == null ? null : origen.label(), destino.label(), r.motivo().trim(), moto.patente + " · " + (origen == null ? "Sin circuito" : origen.label()) + " -> " + destino.label());
    return moto(moto);
  }
  private VentaFicha ventaActiva(UUID motoId) { return db.one("select e from VentaFicha e where e.motovehiculo.id=:moto and e.deletedAt is null and e.canceladaAt is null and e.finalizadaAt is null", VentaFicha.class, Map.of("moto", motoId)); }
  private void assertNoOpenWorkshopRecords(UUID motoId) {
    if (db.count("select count(f) from Ficha f where f.motovehiculo.id=:moto and f.deletedAt is null and f.estado not in (com.avianto.back.FichaState.ENTREGADA, com.avianto.back.FichaState.CANCELADA)", Map.of("moto", motoId)) > 0) throw new BusinessException(409, "La moto tiene una ficha de Taller abierta");
    if (db.count("select count(r) from RepuestoPedido r where r.motovehiculo.id=:moto and r.deletedAt is null and r.estado = com.avianto.back.RepuestoPedidoState.EN_CURSO", Map.of("moto", motoId)) > 0) throw new BusinessException(409, "La moto tiene pedidos de repuestos en curso");
    if (db.count("select count(p) from Pago p where p.ficha.motovehiculo.id=:moto and p.ficha.deletedAt is null and p.ficha.estado not in (com.avianto.back.FichaState.ENTREGADA, com.avianto.back.FichaState.CANCELADA) and p.anuladoAt is null", Map.of("moto", motoId)) > 0 || db.count("select count(p) from Pago p where p.repuestoPedido.motovehiculo.id=:moto and p.repuestoPedido.estado not in (com.avianto.back.RepuestoPedidoState.COMPLETADO, com.avianto.back.RepuestoPedidoState.CANCELADO) and p.anuladoAt is null", Map.of("moto", motoId)) > 0) throw new BusinessException(409, "La moto tiene pagos registrados en operaciones abiertas");
  }
  public MotorcycleResponse completarVenta(UUID id) {
    VentaFicha venta = db.one("select e from VentaFicha e where e.motovehiculo.id=:moto and e.deletedAt is null and e.canceladaAt is null and e.finalizadaAt is null order by e.createdAt desc", VentaFicha.class, Map.of("moto", id));
    if (venta == null) throw new NotFoundException("Ficha de venta inexistente");
    completarFichaVenta(venta.id);
    return moto(venta.motovehiculo);
  }
  public void deleteMotorcycle(UUID id) {
    Motovehiculo e = db.get(Motovehiculo.class, id);
    if (db.count("select count(f) from Ficha f where f.motovehiculo.id=:id and f.deletedAt is null", Map.of("id", id)) > 0) throw new BusinessException(409, "La moto tiene fichas activas");
    if (db.count("select count(f) from VentaFicha f where f.motovehiculo.id=:id and f.deletedAt is null", Map.of("id", id)) > 0) throw new BusinessException(409, "La moto tiene una ficha de venta");
    deleted(e); touch(e); audit("Motovehículos", "ELIMINAR", e.patente);
  }
  public MotorcycleResponse updateMotoConfig(UUID id, MotoConfigServiceRequest r) {
    Motovehiculo e = db.get(Motovehiculo.class, id);
    if (r.kmServicePeriodo() != null) e.kmServicePeriodo = r.kmServicePeriodo();
    if (r.mesesServicePeriodo() != null) e.mesesServicePeriodo = r.mesesServicePeriodo();
    if (r.serviceObservacionesPresent()) e.serviceObservaciones = blank(r.serviceObservaciones());
    if (r.proximoServiceFechaPresent()) e.proximoServiceFecha = r.proximoServiceFecha();
    audit("Motovehículos", "CONFIG SERVICE", e.patente); return moto(e);
  }
  private void copy(MotorcycleRequest r, Motovehiculo e) {
    MarcaMoto b = db.get(MarcaMoto.class, r.marcaId());
    if (!b.activo || b.deletedAt != null) throw new BusinessException(409, "Marca inactiva");
    e.marca = b; e.modelo = r.modelo().trim(); e.patente = r.patente().trim().toUpperCase(); e.anio = r.anio(); e.kilometraje = r.kilometraje(); e.observaciones = blank(r.observaciones());
  }
  private void requireTallerIngresada(Motovehiculo moto) {
    if (moto.seccion != MotoSection.TALLER || !moto.ingresada || !EnumSet.of(MotoState.INGRESADA_TALLER, MotoState.PENDIENTE, MotoState.EN_PROCESO, MotoState.REVISION, MotoState.TERMINADA).contains(moto.estadoOperativo)) throw new BusinessException(409, "La moto debe estar ingresada en Taller");
  }

  private MotorcycleResponse moto(Motovehiculo e) {
    PropietarioMoto o = propietarioActual(e.id);
    return new MotorcycleResponse(e.id, o == null ? null : o.cliente.id, o == null ? null : o.cliente.nombre, e.marca.id, e.marca.nombre, e.modelo, e.patente, e.anio, e.kilometraje, e.seccion == null ? null : e.seccion.label(), e.ingresada, estadoMoto(e), e.kmUltimoService, e.fechaUltimoService, e.proximoServiceFecha, e.kmServicePeriodo, e.mesesServicePeriodo, e.serviceObservaciones, e.observaciones, e.activo, e.createdAt, e.updatedAt, e.imagenActualizadaAt);
  }
  private ProfileResponse profile(Motovehiculo e) {
    PropietarioMoto o = propietarioActual(e.id);
    return new ProfileResponse(e.id, o == null ? null : o.cliente.id, o == null ? null : o.cliente.nombre, e.marca.id, e.marca.nombre, e.modelo, e.patente, e.anio, e.kilometraje, e.seccion == null ? null : e.seccion.label(), e.ingresada, estadoMoto(e), e.kmUltimoService, e.fechaUltimoService, e.kmServicePeriodo, e.mesesServicePeriodo, e.serviceObservaciones, e.observaciones, e.activo, e.createdAt, e.updatedAt, e.imagenActualizadaAt);
  }
  String estadoMoto(UUID motoId) { return estadoMoto(db.get(Motovehiculo.class, motoId)); }
  private String estadoMoto(Motovehiculo moto) { return moto.estadoOperativo == null ? MotoState.DISPONIBLE.label() : moto.estadoOperativo.label(); }
  private MotoState motoStateFilter(String value) {
    try { return MotoState.of(value); }
    catch (BusinessException ignored) {
      return switch (FichaState.of(value)) {
        case PENDIENTE -> MotoState.PENDIENTE;
        case EN_PROCESO -> MotoState.EN_PROCESO;
        case REVISION -> MotoState.REVISION;
        case TERMINADA -> MotoState.TERMINADA;
        case ENTREGADA, CANCELADA -> MotoState.ENTREGADA;
      };
    }
  }
  private PropietarioMoto propietarioActual(UUID motoId) { return db.one("select p from PropietarioMoto p where p.motovehiculo.id=:moto and p.fechaHasta is null and p.deletedAt is null", PropietarioMoto.class, Map.of("moto", motoId)); }
  private void crearFichaVenta(Motovehiculo moto) {
    PropietarioMoto vendedor = propietarioActual(moto.id);
    if (vendedor == null) throw new BusinessException(409, "La moto debe tener un propietario actual para ingresar a Ventas");
    VentaFicha ficha = new VentaFicha(); ficha.numero = "V-" + db.nextVal("ficha_venta_numero_seq"); ficha.motovehiculo = moto; ficha.vendedor = vendedor.cliente;
    db.persist(ficha);
    for (VentaChecklistPlantilla plantilla : db.all("select e from VentaChecklistPlantilla e where e.deletedAt is null and e.activo=true order by e.orden, e.etiqueta", VentaChecklistPlantilla.class, Map.of())) {
      VentaFichaItem item = new VentaFichaItem(); item.fichaVenta = ficha; item.etiqueta = plantilla.etiqueta; item.orden = plantilla.orden; item.obligatorio = plantilla.obligatorio; item.variable = plantilla.variable;
      ficha.items.add(item); db.persist(item);
    }
    audit("VENTAS", "CREAR FICHA", ficha.numero + " · " + moto.patente);
  }
  public List<AutocompleteResponse> motorcycleAutocomplete(String q) {
    return db.all("select e from Motovehiculo e join e.marca where e.deletedAt is null and e.activo=true and (" + SearchNormalizer.jpql("e.modelo") + " like :q or " + SearchNormalizer.jpql("e.patente") + " like :q) order by e.patente", Motovehiculo.class, Map.of("q", SearchNormalizer.likePattern(q))).stream().limit(15).map(e -> new AutocompleteResponse(e.id, e.patente, e.marca.nombre + " " + e.modelo)).toList();
  }

  // ---------- Propietarios (toda la historia; actual = fechaHasta null) ----------
  public List<OwnerResponse> owners(UUID motoId) {
    db.get(Motovehiculo.class, motoId);
    return db.all("select e from PropietarioMoto e join e.cliente where e.motovehiculo.id=:moto and e.deletedAt is null order by e.fechaDesde desc", PropietarioMoto.class, Map.of("moto", motoId)).stream().map(this::owner).toList();
  }
  // Corrige un dueño mal cargado: reescribe el período vigente sin registrar una transferencia.
  private void corregirPropietario(Motovehiculo moto, UUID clienteId) {
    PropietarioMoto actual = propietarioActual(moto.id);
    if (actual == null) { assignInitialOwner(moto.id, clienteId); return; }
    Cliente anterior = actual.cliente;
    if (anterior.id.equals(clienteId)) return;
    Cliente nuevo = db.get(Cliente.class, clienteId);
    if (!nuevo.activo || nuevo.deletedAt != null) throw new BusinessException(409, "Cliente inactivo");
    if (moto.estadoOperativo == MotoState.TRANSFERENCIA_EN_PROCESO) throw new BusinessException(409, "Cancelá la transferencia en proceso antes de corregir el dueño");
    for (VentaFicha venta : db.all("select e from VentaFicha e where e.motovehiculo.id=:moto and e.deletedAt is null and e.canceladaAt is null and e.finalizadaAt is null", VentaFicha.class, Map.of("moto", moto.id))) {
      if (venta.comprador != null && venta.comprador.id.equals(nuevo.id)) throw new BusinessException(409, "Ese cliente figura como comprador en la venta abierta de la moto; cambiá el comprador antes de corregir el dueño");
      venta.vendedor = nuevo;
    }
    // Las fichas y pedidos cargados desde que figura el dueño equivocado pasan al correcto.
    Map<String,Object> desde = p(); desde.put("moto", moto.id); desde.put("cliente", anterior.id); desde.put("desde", actual.createdAt);
    db.all("select e from Ficha e where e.motovehiculo.id=:moto and e.cliente.id=:cliente and e.createdAt>=:desde", Ficha.class, desde).forEach(ficha -> ficha.cliente = nuevo);
    db.all("select e from RepuestoPedido e where e.motovehiculo.id=:moto and e.cliente.id=:cliente and e.createdAt>=:desde", RepuestoPedido.class, desde).forEach(pedido -> pedido.cliente = nuevo);
    actual.cliente = nuevo;
    audit("Motovehículos", "CORREGIR DUEÑO", "Motovehiculo", moto.id, anterior.nombre, nuevo.nombre, null, moto.patente + " · " + anterior.nombre + " -> " + nuevo.nombre);
  }
  private void assignInitialOwner(UUID motoId, UUID clientId) {
    Motovehiculo m = db.get(Motovehiculo.class, motoId);
    Cliente c = db.get(Cliente.class, clientId);
    if (!c.activo || c.deletedAt != null) throw new BusinessException(409, "Cliente inactivo");
    PropietarioMoto actual = propietarioActual(motoId);
    if (actual != null) throw new BusinessException(409, "La moto ya tiene un propietario actual");
    PropietarioMoto n = new PropietarioMoto(); n.motovehiculo = m; n.cliente = c; n.fechaDesde = today();
    db.persist(n);
  }
  public PageResponse<TransferResponse> transfers(String q, LocalDate desde, LocalDate hasta, int page, int size, String sort, String dir) {
    Map<String,Object> ps = p();
    String where = " where e.deletedAt is null";
    if (q != null && !q.isBlank()) { where += " and (" + SearchNormalizer.jpql("e.motovehiculo.patente") + " like :q or " + SearchNormalizer.jpql("e.clienteAnterior.nombre") + " like :q or " + SearchNormalizer.jpql("e.clienteNuevo.nombre") + " like :q or " + SearchNormalizer.jpql("coalesce(f.numero,'')") + " like :q)"; ps.put("q", SearchNormalizer.likePattern(q)); }
    if (desde != null) { where += " and (e.fechaTransferencia>=:desde or (e.fechaTransferencia is null and e.createdAt>=:desdeCreada))"; ps.put("desde", desde); ps.put("desdeCreada", desde.atStartOfDay(ARGENTINA).toInstant()); }
    if (hasta != null) { where += " and (e.fechaTransferencia<=:hasta or (e.fechaTransferencia is null and e.createdAt<:hastaCreada))"; ps.put("hasta", hasta); ps.put("hastaCreada", hasta.plusDays(1).atStartOfDay(ARGENTINA).toInstant()); }
    return page("from TransferenciaMoto e join e.motovehiculo join e.clienteAnterior join e.clienteNuevo left join e.fichaVenta f", where, "from TransferenciaMoto e left join e.fichaVenta f", ps, page, size, sortable(sort, Set.of("fechaTransferencia", "createdAt"), "fechaTransferencia"), dir, x -> transfer((TransferenciaMoto) x));
  }
  public List<TransferResponse> transfersForMotorcycle(UUID motoId) {
    db.get(Motovehiculo.class, motoId);
    return db.all("select e from TransferenciaMoto e join e.motovehiculo join e.clienteAnterior join e.clienteNuevo where e.motovehiculo.id=:moto and e.deletedAt is null order by e.fechaTransferencia desc, e.createdAt desc", TransferenciaMoto.class, Map.of("moto", motoId)).stream().map(this::transfer).toList();
  }
  public TransferResponse createTransfer(TransferRequest r) {
    throw new BusinessException(409, "La transferencia de venta debe iniciarse desde su ficha de venta");
  }
  public TransferResponse updateTransfer(UUID id, TransferUpdateRequest r) {
    throw new BusinessException(409, "El registro de transferencias es de solo lectura; usá la ficha de venta");
  }
  public void deleteTransfer(UUID id) {
    throw new BusinessException(409, "El registro de transferencias es de solo lectura; usá la ficha de venta");
  }
  private OwnerResponse owner(PropietarioMoto e) { return new OwnerResponse(e.id, e.cliente.id, e.cliente.nombre, e.fechaDesde, e.fechaHasta, e.fechaHasta == null, e.observaciones); }
  private TransferResponse transfer(TransferenciaMoto e) { return new TransferResponse(e.id, e.motovehiculo.id, e.motovehiculo.patente, e.motovehiculo.marca.nombre + " " + e.motovehiculo.modelo, e.clienteAnterior.id, e.clienteAnterior.nombre, e.clienteNuevo.id, e.clienteNuevo.nombre, e.fechaTransferencia, e.observaciones, e.realizadaPor == null ? null : e.realizadaPor.nombre, e.createdAt, e.fichaVenta == null ? null : e.fichaVenta.id, e.citaFecha, e.citaHora, e.citaLugar, e.asistenciaAt, e.asistenciaPor == null ? null : e.asistenciaPor.nombre, e.canceladaAt, e.canceladaPor == null ? null : e.canceladaPor.nombre, e.finalizadaAt, e.finalizadaPor == null ? null : e.finalizadaPor.nombre); }

  // ---------- Fichas de venta ----------
  public PageResponse<VentaFichaResponse> ventaFichas(String q, UUID motoId, String estado, int page, int size, String sort, String dir) {
    Map<String,Object> ps = p();
    String where = " where e.deletedAt is null";
    if (q != null && !q.isBlank()) { where += " and (" + SearchNormalizer.jpql("e.numero") + " like :q or " + SearchNormalizer.jpql("e.motovehiculo.patente") + " like :q or " + SearchNormalizer.jpql("coalesce(c.nombre,'')") + " like :q)"; ps.put("q", SearchNormalizer.likePattern(q)); }
    if (motoId != null) { where += " and e.motovehiculo.id=:moto"; ps.put("moto", motoId); }
    if (estado != null && !estado.isBlank()) {
      if ("Cancelada".equals(estado)) where += " and e.canceladaAt is not null";
      else if ("Vendida".equals(estado)) where += " and e.finalizadaAt is not null";
      else { where += " and e.canceladaAt is null and e.finalizadaAt is null and e.motovehiculo.estadoOperativo=:estado"; ps.put("estado", MotoState.of(estado)); }
    }
    return page("from VentaFicha e join e.motovehiculo left join e.comprador c", where, "from VentaFicha e left join e.comprador c", ps, page, size, sortable(sort, Set.of("numero", "createdAt", "updatedAt"), "createdAt"), dir, x -> ventaFicha((VentaFicha) x));
  }
  public VentaFichaResponse ventaFicha(UUID id) { return ventaFicha(db.get(VentaFicha.class, id)); }
  public VentaFichaResponse sincronizarVentaChecklist(UUID fichaId) {
    VentaFicha ficha = ventaFichaForUpdate(fichaId);
    sincronizarChecklist(ficha);
    return ventaFicha(ficha);
  }
  public VentaFichaResponse ventaFichaPorMoto(UUID motoId) {
    VentaFicha ficha = db.one("select e from VentaFicha e where e.motovehiculo.id=:moto and e.deletedAt is null and e.canceladaAt is null and e.finalizadaAt is null order by e.createdAt desc", VentaFicha.class, Map.of("moto", motoId));
    if (ficha == null) ficha = db.one("select e from VentaFicha e where e.motovehiculo.id=:moto and e.deletedAt is null order by e.createdAt desc", VentaFicha.class, Map.of("moto", motoId));
    if (ficha == null) throw new NotFoundException("Ficha de venta inexistente");
    return ventaFicha(ficha);
  }
  public List<VentaChecklistPlantillaResponse> ventaChecklistPlantillas(boolean includeDeleted) {
    return db.all("select e from VentaChecklistPlantilla e where 1=1" + active(includeDeleted) + " order by e.orden, e.etiqueta", VentaChecklistPlantilla.class, Map.of()).stream().map(this::ventaChecklistPlantilla).toList();
  }
  public VentaChecklistPlantillaResponse createVentaChecklistPlantilla(VentaChecklistPlantillaRequest r) {
    VentaChecklistPlantilla e = new VentaChecklistPlantilla(); copyVentaChecklistPlantilla(r, e); db.persist(e); audit("VENTAS", "CREAR PLANTILLA", e.etiqueta); return ventaChecklistPlantilla(e);
  }
  public VentaChecklistPlantillaResponse updateVentaChecklistPlantilla(UUID id, VentaChecklistPlantillaRequest r) {
    VentaChecklistPlantilla e = db.get(VentaChecklistPlantilla.class, id); copyVentaChecklistPlantilla(r, e); audit("VENTAS", "EDITAR PLANTILLA", e.etiqueta); return ventaChecklistPlantilla(e);
  }
  public void deleteVentaChecklistPlantilla(UUID id) {
    VentaChecklistPlantilla e = db.get(VentaChecklistPlantilla.class, id); deleted(e); audit("VENTAS", "ELIMINAR PLANTILLA", e.etiqueta);
  }
  private void copyVentaChecklistPlantilla(VentaChecklistPlantillaRequest r, VentaChecklistPlantilla e) { e.etiqueta = r.etiqueta().trim(); e.orden = r.orden(); e.variable = Boolean.TRUE.equals(r.variable()); e.obligatorio = r.obligatorio() && !e.variable; if (r.activo() != null) e.activo = r.activo(); }
  private VentaChecklistPlantillaResponse ventaChecklistPlantilla(VentaChecklistPlantilla e) { return new VentaChecklistPlantillaResponse(e.id, e.etiqueta, e.orden, e.obligatorio, e.activo, e.createdAt, e.updatedAt, e.variable); }
  public VentaFichaResponse updateVentaChecklistItem(UUID fichaId, UUID itemId, VentaChecklistItemRequest r) {
    VentaFicha ficha = ventaFichaForUpdate(fichaId); assertVentaMutable(ficha);
    VentaFichaItem item = ficha.items.stream().filter(i -> i.id.equals(itemId)).findFirst().orElseThrow(() -> new NotFoundException("Ítem de venta inexistente"));
    item.estado = VentaChecklistState.of(r.estado());
    if (item.obligatorio && item.estado == VentaChecklistState.NO_APLICA) throw new BusinessException(422, "Un ítem obligatorio debe marcarse como realizado");
    if (item.estado == VentaChecklistState.REALIZADO) { item.realizadoAt = Instant.now(); item.realizadoPor = actor(); }
    else { item.realizadoAt = null; item.realizadoPor = null; }
    audit("VENTAS", "CHECKLIST", ficha.numero + " · " + item.etiqueta + " -> " + item.estado.label());
    return ventaFicha(ficha);
  }
  public VentaFichaResponse updateVentaComprador(UUID fichaId, VentaCompradorRequest r) {
    VentaFicha ficha = ventaFichaForUpdate(fichaId); assertVentaMutable(ficha);
    if (ficha.motovehiculo.estadoOperativo != MotoState.EN_VENTA || (ficha.transferencia != null && ficha.transferencia.canceladaAt == null)) throw new BusinessException(409, "El comprador no puede cambiarse cuando la transferencia ya fue iniciada");
    Cliente comprador = db.get(Cliente.class, r.compradorId());
    if (!comprador.activo || comprador.deletedAt != null) throw new BusinessException(409, "Cliente inactivo");
    if (comprador.id.equals(ficha.vendedor.id)) throw new BusinessException(409, "El comprador no puede ser el propietario actual");
    ficha.comprador = comprador;
    audit("VENTAS", "COMPRADOR", ficha.numero + " · " + comprador.nombre);
    return ventaFicha(ficha);
  }
  public VentaFichaResponse iniciarTransferenciaVenta(UUID fichaId) {
    VentaFicha ficha = ventaFichaForUpdate(fichaId); assertVentaMutable(ficha);
    sincronizarChecklist(ficha);
    if (ficha.motovehiculo.estadoOperativo != MotoState.EN_VENTA || !ficha.motovehiculo.ingresada) throw new BusinessException(409, "La ficha no está en venta");
    if (ficha.comprador == null) throw new BusinessException(422, "Seleccioná un comprador antes de iniciar la transferencia");
    if (!ficha.comprador.activo || ficha.comprador.deletedAt != null) throw new BusinessException(409, "El comprador está inactivo");
    if (ficha.comprador.id.equals(ficha.vendedor.id)) throw new BusinessException(409, "El comprador no puede ser el propietario actual");
    if (!obligatoriosCompletos(ficha)) throw new BusinessException(422, "Completá los ítems obligatorios antes de iniciar la transferencia");
    if (ficha.transferencia != null && ficha.transferencia.canceladaAt == null) throw new BusinessException(409, "La ficha ya tiene una transferencia en proceso");
    PropietarioMoto actual = propietarioActual(ficha.motovehiculo.id);
    if (actual == null || !actual.cliente.id.equals(ficha.vendedor.id)) throw new BusinessException(409, "El propietario actual no coincide con el vendedor de la ficha");
    TransferenciaMoto transferencia = ficha.transferencia;
    boolean nuevaTransferencia = transferencia == null;
    if (transferencia == null) {
      transferencia = new TransferenciaMoto(); transferencia.motovehiculo = ficha.motovehiculo; transferencia.clienteAnterior = ficha.vendedor; transferencia.fichaVenta = ficha; ficha.transferencia = transferencia;
    }
    transferencia.clienteAnterior = ficha.vendedor; transferencia.clienteNuevo = ficha.comprador; transferencia.realizadaPor = actor(); transferencia.fechaTransferencia = null; transferencia.citaFecha = null; transferencia.citaHora = null; transferencia.citaLugar = null; transferencia.asistenciaAt = null; transferencia.asistenciaPor = null; transferencia.canceladaAt = null; transferencia.canceladaPor = null;
    if (nuevaTransferencia) db.persist(transferencia);
    ficha.motovehiculo.estadoOperativo = MotoState.TRANSFERENCIA_EN_PROCESO;
    db.flush();
    audit("VENTAS", "INICIAR TRANSFERENCIA", ficha.numero + " · " + ficha.vendedor.nombre + " -> " + ficha.comprador.nombre);
    return ventaFicha(ficha);
  }
  public VentaFichaResponse cancelarTransferenciaVenta(UUID fichaId) {
    VentaFicha ficha = ventaFichaForUpdate(fichaId); TransferenciaMoto transferencia = transferenciaActiva(ficha);
    transferencia.canceladaAt = Instant.now(); transferencia.canceladaPor = actor(); ficha.comprador = null; ficha.motovehiculo.estadoOperativo = MotoState.EN_VENTA;
    audit("VENTAS", "CANCELAR TRANSFERENCIA", ficha.numero + " · " + transferencia.clienteAnterior.nombre + " -> " + transferencia.clienteNuevo.nombre);
    return ventaFicha(ficha);
  }
  public VentaFichaResponse programarCitaVenta(UUID fichaId, VentaCitaRequest r) {
    VentaFicha ficha = ventaFichaForUpdate(fichaId); TransferenciaMoto transferencia = transferenciaActiva(ficha);
    if (transferencia.asistenciaAt != null) throw new BusinessException(409, "La asistencia ya fue registrada");
    transferencia.citaFecha = r.fecha(); transferencia.citaHora = r.hora(); transferencia.citaLugar = r.lugar().trim();
    audit("VENTAS", "CITA", ficha.numero + " · " + transferencia.citaFecha + " " + transferencia.citaHora);
    return ventaFicha(ficha);
  }
  public VentaFichaResponse registrarAsistenciaVenta(UUID fichaId) {
    VentaFicha ficha = ventaFichaForUpdate(fichaId); TransferenciaMoto transferencia = transferenciaActiva(ficha);
    if (!citaCompleta(transferencia)) throw new BusinessException(422, "Completá la cita antes de registrar asistencia");
    if (LocalDateTime.of(transferencia.citaFecha, transferencia.citaHora).isAfter(LocalDateTime.now(ZoneId.of("America/Argentina/Buenos_Aires")))) throw new BusinessException(422, "No puede registrarse asistencia a una cita futura");
    if (transferencia.asistenciaAt != null) throw new BusinessException(409, "La asistencia ya fue registrada");
    transferencia.asistenciaAt = Instant.now(); transferencia.asistenciaPor = actor();
    audit("VENTAS", "ASISTENCIA", ficha.numero + " · " + transferencia.citaFecha + " " + transferencia.citaHora);
    return ventaFicha(ficha);
  }
  public VentaFichaResponse completarFichaVenta(UUID fichaId) {
    VentaFicha ficha = ventaFichaForUpdate(fichaId); assertVentaMutable(ficha);
    sincronizarChecklist(ficha);
    TransferenciaMoto transferencia = transferenciaActiva(ficha);
    if (ficha.comprador == null || !obligatoriosCompletos(ficha)) throw new BusinessException(422, "La venta requiere comprador y checklist obligatorio completo");
    if (!ficha.comprador.activo || ficha.comprador.deletedAt != null) throw new BusinessException(409, "El comprador está inactivo");
    if (!citaCompleta(transferencia) || transferencia.asistenciaAt == null) throw new BusinessException(422, "La venta requiere cita completa y asistencia registrada");
    PropietarioMoto actual = propietarioActual(ficha.motovehiculo.id);
    if (actual == null || !actual.cliente.id.equals(ficha.vendedor.id)) throw new BusinessException(409, "El propietario actual no coincide con el vendedor de la ficha");
    LocalDate fecha = today();
    actual.fechaHasta = fecha;
    db.flush();
    PropietarioMoto nuevo = new PropietarioMoto(); nuevo.motovehiculo = ficha.motovehiculo; nuevo.cliente = ficha.comprador; nuevo.fechaDesde = fecha; nuevo.observaciones = "Venta " + ficha.numero;
    db.persist(nuevo);
    AppUser actor = actor();
    transferencia.fechaTransferencia = fecha; transferencia.finalizadaAt = Instant.now(); transferencia.finalizadaPor = actor;
    ficha.finalizadaAt = transferencia.finalizadaAt; ficha.finalizadaPor = actor;
    ficha.motovehiculo.estadoOperativo = MotoState.VENDIDA; ficha.motovehiculo.ingresada = false;
    audit("VENTAS", "COMPLETAR", ficha.numero + " · " + ficha.vendedor.nombre + " -> " + ficha.comprador.nombre);
    return ventaFicha(ficha);
  }
  private VentaFicha ventaFichaForUpdate(UUID id) { return db.getForUpdate(VentaFicha.class, id); }
  private void assertVentaMutable(VentaFicha ficha) { if (ficha.canceladaAt != null || ficha.finalizadaAt != null || ficha.motovehiculo.estadoOperativo == MotoState.VENDIDA || (ficha.transferencia != null && ficha.transferencia.finalizadaAt != null)) throw new BusinessException(409, "La venta ya fue finalizada o cancelada"); }
  private TransferenciaMoto transferenciaActiva(VentaFicha ficha) {
    assertVentaMutable(ficha);
    if (ficha.motovehiculo.estadoOperativo != MotoState.TRANSFERENCIA_EN_PROCESO || ficha.transferencia == null || ficha.transferencia.canceladaAt != null) throw new BusinessException(409, "La ficha no tiene una transferencia en proceso");
    return ficha.transferencia;
  }
  private void sincronizarChecklist(VentaFicha ficha) {
    if (ficha.finalizadaAt != null || ficha.canceladaAt != null || ficha.motovehiculo.estadoOperativo != MotoState.EN_VENTA) return;
    List<VentaChecklistPlantilla> plantillas = db.all("select e from VentaChecklistPlantilla e where e.deletedAt is null and e.activo=true order by e.orden, e.etiqueta", VentaChecklistPlantilla.class, Map.of());
    for (VentaChecklistPlantilla plantilla : plantillas) {
      VentaFichaItem existente = ficha.items.stream().filter(item -> item.etiqueta.equals(plantilla.etiqueta)).findFirst().orElse(null);
      if (existente != null) {
        existente.orden = plantilla.orden;
        existente.obligatorio = plantilla.obligatorio;
        existente.variable = plantilla.variable;
        continue;
      }
      VentaFichaItem item = new VentaFichaItem(); item.fichaVenta = ficha; item.etiqueta = plantilla.etiqueta; item.orden = plantilla.orden; item.obligatorio = plantilla.obligatorio; item.variable = plantilla.variable;
      ficha.items.add(item); db.persist(item);
    }
  }
  private boolean obligatoriosCompletos(VentaFicha ficha) { return !ficha.items.isEmpty() && ficha.items.stream().filter(i -> i.obligatorio).allMatch(i -> i.estado == VentaChecklistState.REALIZADO); }
  private boolean citaCompleta(TransferenciaMoto transferencia) { return transferencia.citaFecha != null && transferencia.citaHora != null && transferencia.citaLugar != null && !transferencia.citaLugar.isBlank(); }
  private VentaFichaResponse ventaFicha(VentaFicha ficha) {
    List<VentaFichaItemResponse> items = ficha.items.stream().sorted(Comparator.comparingInt(i -> i.orden)).map(i -> new VentaFichaItemResponse(i.id, i.etiqueta, i.orden, i.obligatorio, i.estado.label(), i.realizadoAt, i.realizadoPor == null ? null : i.realizadoPor.nombre, i.variable)).toList();
    TransferenciaMoto transferencia = ficha.transferencia;
    VentaTransferenciaResponse transferenciaDto = transferencia == null ? null : new VentaTransferenciaResponse(transferencia.id, transferencia.fechaTransferencia, transferencia.citaFecha, transferencia.citaHora, transferencia.citaLugar, transferencia.asistenciaAt, transferencia.asistenciaPor == null ? null : transferencia.asistenciaPor.nombre, transferencia.canceladaAt, transferencia.canceladaPor == null ? null : transferencia.canceladaPor.nombre, transferencia.finalizadaAt, transferencia.finalizadaPor == null ? null : transferencia.finalizadaPor.nombre, transferencia.createdAt);
    return new VentaFichaResponse(ficha.id, ficha.numero, ficha.motovehiculo.id, ficha.motovehiculo.patente, ficha.motovehiculo.marca.nombre + " " + ficha.motovehiculo.modelo, ficha.vendedor.id, ficha.vendedor.nombre, ficha.comprador == null ? null : ficha.comprador.id, ficha.comprador == null ? null : ficha.comprador.nombre, ficha.canceladaAt != null ? "Cancelada" : ficha.finalizadaAt != null ? "Vendida" : estadoMoto(ficha.motovehiculo), obligatoriosCompletos(ficha), ficha.finalizadaAt, ficha.finalizadaPor == null ? null : ficha.finalizadaPor.nombre, ficha.canceladaAt, ficha.canceladaPor == null ? null : ficha.canceladaPor.nombre, ficha.canceladaMotivo, items, transferenciaDto, ficha.createdAt, ficha.updatedAt, ficha.motovehiculo.imagenActualizadaAt);
  }

  // ---------- Service ----------
  public List<ServiceResponse> services(UUID motoId) {
    db.get(Motovehiculo.class, motoId);
    return db.all("select e from ServiceMoto e join e.motovehiculo left join e.ficha where e.motovehiculo.id=:moto order by e.fecha desc", ServiceMoto.class, Map.of("moto", motoId)).stream().map(this::service).toList();
  }
  public PageResponse<ServiceResponse> serviceHistory(UUID motoId, LocalDate desde, LocalDate hasta, int page, int size, String sort, String dir) {
    db.get(Motovehiculo.class, motoId);
    Map<String,Object> ps = p(); ps.put("moto", motoId);
    String w = " where e.motovehiculo.id=:moto";
    if (desde != null) { w += " and e.fecha>=:desde"; ps.put("desde", desde); }
    if (hasta != null) { w += " and e.fecha<=:hasta"; ps.put("hasta", hasta); }
    return page("from ServiceMoto e join e.motovehiculo left join e.ficha", w, "from ServiceMoto e", ps, page, size, sortable(sort, Set.of("fecha", "kilometraje", "createdAt"), "fecha"), dir, x -> service((ServiceMoto) x));
  }
  public ServiceResponse addService(UUID motoId, ServiceRequest req) {
    if (req.kilometraje() == null || req.kilometraje() < 0) throw new BusinessException(400, "Kilometraje inválido");
    Motovehiculo m = db.get(Motovehiculo.class, motoId);
    LocalDate fecha = req.fecha() == null ? today() : req.fecha();
    if (fecha.isAfter(today())) throw new BusinessException(422, "La fecha del service no puede ser futura");
    Ficha ficha = req.fichaId() == null ? null : db.get(Ficha.class, req.fichaId());
    assertValidFichaLink(ficha, m, "El service");
    if (!fecha.isBefore(today()) && m.kilometraje != null && req.kilometraje() < m.kilometraje) throw new BusinessException(409, "El kilometraje no puede ser menor al actual de la moto (" + m.kilometraje + " km)");
    ServiceMoto e = new ServiceMoto();
    e.motovehiculo = m; e.ficha = ficha;
    e.kilometraje = req.kilometraje(); e.fecha = fecha; e.observaciones = blank(req.observaciones()); e.realizadoPor = actor();
    db.persist(e);
    if (m.fechaUltimoService == null || !e.fecha.isBefore(m.fechaUltimoService)) {
      if (m.kmUltimoService != null && e.kilometraje < m.kmUltimoService) throw new BusinessException(409, "El kilometraje no puede ser menor al último service de esa fecha");
      m.kmUltimoService = e.kilometraje; m.fechaUltimoService = e.fecha;
    }
    if (m.kilometraje == null || e.kilometraje > m.kilometraje) m.kilometraje = e.kilometraje;
    // Un service nuevo inicia un ciclo nuevo: la fecha manual anterior deja de aplicar y vuelve el cálculo automático.
    m.proximoServiceFecha = null;
    audit("Services", "REGISTRAR", m.patente + " km " + e.kilometraje);
    return service(e);
  }
  public ServiceResponse updateService(UUID motoId, UUID serviceId, ServiceUpdateRequest req) {
    if (req.kilometraje() == null || req.kilometraje() < 0) throw new BusinessException(400, "Kilometraje inválido");
    Motovehiculo m = db.get(Motovehiculo.class, motoId);
    ServiceMoto e = db.get(ServiceMoto.class, serviceId);
    if (!e.motovehiculo.id.equals(m.id)) throw new BusinessException(422, "El service no pertenece a esta moto");
    LocalDate fecha = req.fecha() == null ? today() : req.fecha();
    if (fecha.isAfter(today())) throw new BusinessException(422, "La fecha del service no puede ser futura");
    List<ServiceMoto> otros = db.all("select e from ServiceMoto e where e.motovehiculo.id=:moto and e.id<>:id order by e.fecha desc, e.createdAt desc", ServiceMoto.class, Map.of("moto", motoId, "id", serviceId));
    if (!otros.isEmpty() && !fecha.isBefore(otros.get(0).fecha) && otros.get(0).kilometraje != null && req.kilometraje() < otros.get(0).kilometraje) throw new BusinessException(409, "El kilometraje no puede ser menor al último service de esa fecha");
    e.kilometraje = req.kilometraje(); e.fecha = fecha; e.observaciones = blank(req.observaciones());
    List<ServiceMoto> todos = new ArrayList<>(otros); todos.add(e);
    ServiceMoto ultimo = todos.stream().max(Comparator.comparing((ServiceMoto s) -> s.fecha).thenComparing(s -> s.createdAt)).orElse(e);
    m.kmUltimoService = ultimo.kilometraje; m.fechaUltimoService = ultimo.fecha;
    if (m.kilometraje == null || e.kilometraje > m.kilometraje) m.kilometraje = e.kilometraje;
    audit("Services", "EDITAR", m.patente + " km " + e.kilometraje + " fecha " + e.fecha);
    return service(e);
  }
  private ServiceResponse service(ServiceMoto e) { return new ServiceResponse(e.id, e.motovehiculo.id, e.ficha == null ? null : e.ficha.id, e.ficha == null ? null : e.ficha.numero, e.kilometraje, e.fecha, e.observaciones, e.realizadoPor == null ? null : e.realizadoPor.nombre, e.createdAt); }
  private void assertValidFichaLink(Ficha ficha, Motovehiculo moto, String entity) {
    if (ficha != null && (ficha.deletedAt != null || ficha.estado == FichaState.CANCELADA || !ficha.motovehiculo.id.equals(moto.id) || ficha.trabajos.stream().noneMatch(t -> t.estadoTrabajo != TrabajoState.CANCELADO))) throw new BusinessException(422, entity + " no puede asociarse a una ficha inválida");
  }
  public List<NextServiceResponse> nextServices() {
    LocalDate h = today();
    return db.all("select e from Motovehiculo e join e.marca where e.deletedAt is null and e.activo=true and e.estadoOperativo <> com.avianto.back.MotoState.VENDIDA order by e.patente", Motovehiculo.class, Map.of()).stream().map(m -> {
PropietarioMoto o = propietarioActual(m.id);
      int perKm = m.kmServicePeriodo == null ? 5000 : m.kmServicePeriodo;
      int perM = m.mesesServicePeriodo == null ? 6 : m.mesesServicePeriodo;
      Integer base = m.kmUltimoService != null ? m.kmUltimoService : m.kilometraje;
      Integer proxKm = base == null ? null : base + perKm;
      int kmFaltan = proxKm == null ? 0 : Math.max(0, proxKm - (m.kilometraje == null ? 0 : m.kilometraje));
      boolean atrasadoKm = proxKm != null && m.kilometraje != null && m.kilometraje >= proxKm;
      // La fecha cargada a mano tiene prioridad sobre la calculada desde el último service.
      LocalDate proxFecha = m.proximoServiceFecha != null ? m.proximoServiceFecha : m.fechaUltimoService == null ? null : m.fechaUltimoService.plusMonths(perM);
      Long diasFaltan = proxFecha == null ? null : ChronoUnit.DAYS.between(h, proxFecha);
      boolean atrasadoFecha = proxFecha != null && !proxFecha.isAfter(h); // el mismo día ya toca avisar
      boolean sinRef = m.kmUltimoService == null && m.fechaUltimoService == null && m.proximoServiceFecha == null;
      return new NextServiceResponse(m.id, m.patente, o == null ? null : o.cliente.nombre, m.marca.nombre + " " + m.modelo, m.kilometraje, m.kmUltimoService, m.fechaUltimoService, m.kmServicePeriodo, m.mesesServicePeriodo, proxKm, kmFaltan, proxFecha, diasFaltan, atrasadoKm, atrasadoFecha, sinRef);
    }).toList();
  }

  // ---------- Fichas ----------
  public PageResponse<FichaResponse> fichas(String q, UUID clienteId, UUID motoId, String patente, String estado, String estadoPago, LocalDate desde, LocalDate hasta, boolean deleted, int page, int size, String sort, String dir) {
    Map<String,Object> ps = p();
    boolean onlyDeleted = estado != null && "Eliminadas".equalsIgnoreCase(estado.trim());
    String w = " where 1=1" + active(deleted || onlyDeleted);
    if (q != null && !q.isBlank()) { w += " and (" + SearchNormalizer.jpql("e.numero") + " like :q or " + SearchNormalizer.jpql("e.cliente.nombre") + " like :q or " + SearchNormalizer.jpql("e.motovehiculo.patente") + " like :q)"; ps.put("q", SearchNormalizer.likePattern(q)); }
    if (clienteId != null) { w += " and e.cliente.id=:c"; ps.put("c", clienteId); }
    if (motoId != null) { w += " and e.motovehiculo.id=:m"; ps.put("m", motoId); }
    if (patente != null && !patente.isBlank()) { w += " and " + SearchNormalizer.jpql("e.motovehiculo.patente") + " like :pat"; ps.put("pat", SearchNormalizer.likePattern(patente)); }
    if (onlyDeleted) w += " and e.deletedAt is not null";
    else if (estado != null && !estado.isBlank()) { w += " and e.estado=:s"; ps.put("s", FichaState.of(estado)); }
    if (estadoPago != null && !estadoPago.isBlank()) { w += " and e.estadoPago=:pag"; ps.put("pag", PagoState.of(estadoPago)); }
    if (desde != null) { w += " and e.fechaIngreso>=:desde"; ps.put("desde", desde); }
    if (hasta != null) { w += " and e.fechaIngreso<=:hasta"; ps.put("hasta", hasta); }
    return page("from Ficha e join e.cliente join e.motovehiculo", w, "from Ficha e", ps, page, size, sortable(sort, Set.of("createdAt", "fechaIngreso", "estado", "estadoPago", "total", "numero"), "fechaIngreso"), dir, x -> ficha((Ficha) x));
  }
  public FichaResponse ficha(UUID id) { return ficha(db.get(Ficha.class, id)); }
  public List<RepuestoResponse> repuestosFicha(UUID fichaId) {
    db.get(Ficha.class, fichaId);
    return db.all("select distinct e from RepuestoPedido e join fetch e.motovehiculo join fetch e.cliente left join fetch e.items where e.ficha.id=:ficha and e.deletedAt is null order by e.fecha desc, e.createdAt desc", RepuestoPedido.class, Map.of("ficha", fichaId)).stream().map(this::repuesto).toList();
  }
  public FichaResponse createFicha(FichaRequest r) {
    Ficha e = new Ficha(); copy(r, e);
    requireTallerIngresada(e.motovehiculo);
    requireAtLeastOneTrabajo(e);
    assertNoOpenFicha(e.motovehiculo.id, null);
    e.numero = "F-" + db.nextVal("ficha_numero_seq");
    db.persist(e);
    e.motovehiculo.estadoOperativo = MotoState.PENDIENTE;
    audit("Fichas", "CREAR", e.numero);
    return ficha(e);
  }
  public FichaResponse updateFicha(UUID id, FichaRequest r) { Ficha e = db.getForUpdate(Ficha.class, id); assertEditable(e); if (r.revision() != null && !r.revision().equals(revisionContenido(e))) throw new BusinessException(409, "Otra persona cambió esta ficha mientras la editabas", "FICHA_MODIFICADA"); if (!e.cliente.id.equals(r.clienteId()) || !e.motovehiculo.id.equals(r.motoId())) throw new BusinessException(409, "El cliente y la moto de una ficha existente no pueden cambiarse"); copy(r, e); requireAtLeastOneTrabajo(e); recalcFichaPayment(e); if (e.estado != FichaState.ENTREGADA) { requireTallerIngresada(e.motovehiculo); assertNoOpenFicha(e.motovehiculo.id, e.id); } if (e.estado == FichaState.PENDIENTE) e.motovehiculo.estadoOperativo = MotoState.PENDIENTE; audit("Fichas", "EDITAR", e.numero); return ficha(e); }
  public void deleteFicha(UUID id) { deleteFicha(id, true); }
  public void deleteFicha(UUID id, boolean conservarPagos) {
    Ficha e = db.getForUpdate(Ficha.class, id);
    if (e.deletedAt != null) throw new BusinessException(409, "La ficha ya está eliminada");
    assertWithinEditWindow(e);
    if (fichaOperativaEnTaller(e.estado)) liberarDelTaller(e.motovehiculo);
    deleted(e);
    // Con precisión de microsegundos (la de la base): esta marca identifica lo que se dio de baja junto con la ficha.
    e.deletedAt = e.deletedAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    if (!conservarPagos) eliminarCobros(e);
    audit("Fichas", conservarPagos ? "ELIMINAR" : "ELIMINAR CON PAGOS", e.numero);
  }
  private void eliminarCobros(Ficha e) {
    anularPagosConLaFicha(e.pagos, e.deletedAt);
    recalcFichaPayment(e);
    for (RepuestoPedido p : db.all("select e from RepuestoPedido e where e.ficha.id=:ficha and e.deletedAt is null", RepuestoPedido.class, Map.of("ficha", e.id))) {
      anularPagosConLaFicha(p.pagos, e.deletedAt);
      recalcRepuestoPayment(p);
      deleted(p);
      p.deletedAt = e.deletedAt;
      audit("REPUESTOS", "ELIMINAR", p.numero);
    }
  }
  private void anularPagosConLaFicha(List<Pago> pagos, Instant marca) {
    for (Pago pago : pagos) if (pago.anuladoAt == null) { pago.anuladoAt = marca; pago.anuladoPor = actor(); }
  }
  private void recuperarCobros(Ficha e, Instant marca) {
    reactivarPagos(e.pagos, marca);
    recalcFichaPayment(e);
    for (RepuestoPedido p : db.all("select e from RepuestoPedido e where e.ficha.id=:ficha and e.deletedAt=:marca", RepuestoPedido.class, Map.of("ficha", e.id, "marca", marca))) {
      p.deletedAt = null;
      p.deletedBy = null;
      reactivarPagos(p.pagos, marca);
      recalcRepuestoPayment(p);
      audit("REPUESTOS", "RESTAURAR", p.numero);
    }
  }
  private void reactivarPagos(List<Pago> pagos, Instant marca) {
    for (Pago pago : pagos) if (marca.equals(pago.anuladoAt)) { pago.anuladoAt = null; pago.anuladoPor = null; }
  }
  public void restoreFicha(UUID id) {
    Ficha e = db.getForUpdate(Ficha.class, id);
    if (e.deletedAt == null) throw new BusinessException(409, "La ficha no está eliminada");
    Motovehiculo moto = db.getForUpdate(Motovehiculo.class, e.motovehiculo.id);
    boolean reabreTaller = fichaOperativaEnTaller(e.estado);
    if (reabreTaller) {
      if (moto.deletedAt != null || !moto.activo) throw new BusinessException(409, "No puede recuperarse la ficha porque la moto está eliminada o inactiva");
      boolean liberada = moto.seccion == null && moto.estadoOperativo == MotoState.DISPONIBLE;
      boolean entregadaEnTaller = moto.seccion == MotoSection.TALLER && moto.estadoOperativo == MotoState.ENTREGADA;
      if (moto.ingresada || (!liberada && !entregadaEnTaller)) {
        throw new BusinessException(409, "No puede recuperarse la ficha porque la moto ya cambió de circuito o estado");
      }
    }
    Instant marca = e.deletedAt;
    e.deletedAt = null;
    e.deletedBy = null;
    recuperarCobros(e, marca);
    if (reabreTaller) {
      assertNoOpenFicha(moto.id, e.id);
      moto.seccion = MotoSection.TALLER;
      moto.ingresada = true;
      moto.estadoOperativo = motoStateForFicha(e.estado);
      touch(moto);
    }
    audit("Fichas", "RESTAURAR", e.numero);
  }
  public FichaResponse fichaState(UUID id, StateRequest r) {
    Ficha e = db.get(Ficha.class, id);
    assertNotDeleted(e);
    FichaState before = e.estado; FichaState next = FichaState.of(r.estado());
    if (next == FichaState.CANCELADA && e.estado != FichaState.TERMINADA && e.estado != FichaState.ENTREGADA && e.estado != FichaState.CANCELADA) { assertSinCobros(e.pagos, "La ficha tiene pagos registrados"); e.estado = next; syncMotoAfterFichaCancellation(e); }
    else if (e.estado == FichaState.PENDIENTE && next == FichaState.EN_PROCESO && !e.trabajos.isEmpty()) { e.estado = next; e.motovehiculo.estadoOperativo = MotoState.EN_PROCESO; }
    else if (e.estado == FichaState.EN_PROCESO && next == FichaState.REVISION) {
      if (!trabajosFinalizados(e)) throw new BusinessException(422, "Completá todos los trabajos pendientes antes de enviar la ficha a revisión");
      e.estado = next; e.motovehiculo.estadoOperativo = MotoState.REVISION;
    }
    else if (e.estado == FichaState.REVISION && next == FichaState.EN_PROCESO) { e.estado = next; e.motovehiculo.estadoOperativo = MotoState.EN_PROCESO; }
    else if (e.estado == FichaState.EN_PROCESO && next == FichaState.PENDIENTE) { e.estado = next; e.motovehiculo.estadoOperativo = MotoState.PENDIENTE; }
    else throw new BusinessException(422, "Transición de ficha inválida");
    audit("Fichas", "ESTADO", "Ficha", e.id, before.label(), e.estado.label(), null, e.numero + " -> " + e.estado.label()); return ficha(e);
  }
  public FichaResponse entregarFicha(UUID id) {
    Ficha e = db.getForUpdate(Ficha.class, id);
    assertNotDeleted(e);
    if (e.estado != FichaState.TERMINADA) throw new BusinessException(409, "La ficha debe estar terminada para entregar la moto");
    e.estado = FichaState.ENTREGADA;
    Instant entrega = Instant.now();
    e.fechaEntregaReal = entrega.atZone(ARGENTINA).toLocalDate();
    e.fechaCierre = entrega.plus(Duration.ofDays(15));
    e.motovehiculo.ingresada = false;
    e.motovehiculo.estadoOperativo = MotoState.ENTREGADA;
    audit("Fichas", "ENTREGAR", e.numero);
    return ficha(e);
  }
  public List<PagoResponse> fichaPagos(UUID id) { return pagos(db.get(Ficha.class, id).pagos); }
  public PagoResponse registrarFichaPago(UUID id, PagoRegistroRequest r) {
    Ficha e = db.getForUpdate(Ficha.class, id);
    assertNotDeleted(e);
    if (e.estado == FichaState.CANCELADA) throw new BusinessException(409, "No puede registrarse un pago en una ficha cancelada");
    Pago previous = idempotentPayment(r, e.id, null);
    if (previous != null) return pago(previous);
    String moneda = monedaPago(r);
    if ("USD".equals(moneda) && e.cobroEnPesos) throw new BusinessException(422, "Esta ficha se cobra en pesos: ya tenía pagos en pesos antes de separar los saldos");
    Pago pago = nuevoPago(r, "USD".equals(moneda) ? e.totalUsd : e.total, montoCobrado(e.pagos, moneda)); pago.ficha = e; e.pagos.add(pago); db.persist(pago); recalcFichaPayment(e);
    audit("Fichas", "PAGO", "Pago", pago.id, null, importeAuditado(pago), r.idempotencyKey(), e.numero + " " + importeAuditado(pago)); return pago(pago);
  }
  public PagoResponse anularFichaPago(UUID id, UUID pagoId) {
    Ficha e = db.getForUpdate(Ficha.class, id); Pago pago = pagoDe(e.pagos, pagoId);
    assertNotDeleted(e);
    anularPago(pago); recalcFichaPayment(e); audit("Fichas", "ANULAR PAGO", "Pago", pago.id, "activo", "anulado", null, e.numero + " " + importeAuditado(pago)); return pago(pago);
  }
  private void assertEditable(Ficha e) { assertNotDeleted(e); if (e.estado != FichaState.ENTREGADA) assertNotFinalized(e); assertWithinEditWindow(e); }
  private void assertNotDeleted(Ficha e) { if (e.deletedAt != null) throw new BusinessException(409, "La ficha está eliminada; recuperala para modificarla"); }
  private void assertNotFinalized(Ficha e) { if (e.estado == FichaState.TERMINADA || e.estado == FichaState.ENTREGADA || e.estado == FichaState.CANCELADA) throw new BusinessException(409, "La ficha ya finalizó"); }
  static boolean dentroDelPlazo(Ficha ficha, Instant ahora) {
    return ficha.estado != FichaState.ENTREGADA ||
        (ficha.fechaCierre != null && ahora.isBefore(ficha.fechaCierre));
  }

  private void assertWithinEditWindow(Ficha ficha) {
    if (dentroDelPlazo(ficha, Instant.now())) return;
    AppUser usuario = actor();
    if (usuario != null && usuario.rol != null && esAdministrador(usuario.rol)) return;
    throw new BusinessException(409, ficha.fechaCierre == null
        ? "No se pudo verificar la fecha de entrega."
        : "Venció el plazo de 15 días desde la entrega para editar o eliminar esta ficha.");
  }
  private void copy(FichaRequest r, Ficha e) {
    Cliente c = db.get(Cliente.class, r.clienteId());
    Motovehiculo m = db.get(Motovehiculo.class, r.motoId());
    if (!c.activo || !m.activo || c.deletedAt != null || m.deletedAt != null) throw new BusinessException(409, "Cliente o moto inactivo");
    assertCurrentOwner(c, m);
    e.cliente = c; e.motovehiculo = m;
    e.fechaIngreso = r.fechaIngreso() == null ? today() : r.fechaIngreso();
    e.fechaEntregaEstimada = r.fechaEntregaEstimada();
    e.kilometrajeIngreso = r.kilometrajeIngreso();
    e.vencimiento = r.vencimiento();
    e.observaciones = blank(r.observaciones());
    e.descuentoGlobal = money(r.descuentoGlobal());
    e.iva = r.iva();
    if (e.fechaIngreso.isAfter(today())) throw new BusinessException(422, "La fecha de ingreso no puede ser futura");
    if (e.fechaEntregaEstimada != null && e.fechaEntregaEstimada.isBefore(e.fechaIngreso)) throw new BusinessException(422, "La entrega estimada no puede ser anterior al ingreso");
    if (e.vencimiento != null && e.vencimiento.isBefore(e.fechaIngreso)) throw new BusinessException(422, "El vencimiento no puede ser anterior al ingreso");
    if (e.estado != FichaState.ENTREGADA && e.kilometrajeIngreso != null && e.motovehiculo.kilometraje != null && e.kilometrajeIngreso < e.motovehiculo.kilometraje) throw new BusinessException(422, "El kilometraje de ingreso no puede ser menor al kilometraje actual");
    if (e.estado != FichaState.ENTREGADA && e.kilometrajeIngreso != null && (e.motovehiculo.kilometraje == null || e.kilometrajeIngreso > e.motovehiculo.kilometraje)) e.motovehiculo.kilometraje = e.kilometrajeIngreso;
    replaceTrabajos(e, r.trabajos());
    recalc(e);
  }
  private void replaceTrabajos(Ficha e, List<FichaTrabajoRequest> requests) {
    if (requests == null) throw new BusinessException(400, "La ficha debe tener al menos un trabajo");
    List<FichaTrabajo> old = new ArrayList<>(e.trabajos);
    Set<UUID> retained = new HashSet<>();
    for (FichaTrabajoRequest request : requests.stream().sorted(Comparator.comparing((FichaTrabajoRequest x) -> x.id() == null)).toList()) {
      FichaTrabajo t = request.id() == null ? old.stream().filter(x -> !retained.contains(x.id) && x.estadoTrabajo != TrabajoState.CANCELADO && x.descripcion.equalsIgnoreCase(request.descripcion().trim())).findFirst().orElse(null) : old.stream().filter(x -> x.id.equals(request.id())).findFirst().orElse(null);
      if (request.id() != null && t == null) throw new NotFoundException("El trabajo no existe");
      if (t == null) { t = new FichaTrabajo(); t.ficha = e; e.trabajos.add(t); }
      copyTrabajo(t, request, t.id != null && old.contains(t));
      retained.add(t.id);
    }
    old.stream().filter(x -> !retained.contains(x.id) && x.estadoTrabajo != TrabajoState.CANCELADO).forEach(x -> x.estadoTrabajo = TrabajoState.CANCELADO);
  }
  private void applyTrabajo(Ficha e, FichaTrabajoRequest r, UUID id) {
    FichaTrabajo t = new FichaTrabajo();
    if (id != null) t.id = id;
    t.ficha = e;
    copyTrabajo(t, r, false);
    e.trabajos.add(t);
  }
  private void copyTrabajo(FichaTrabajo t, FichaTrabajoRequest r, boolean existing) {
    t.descripcion = capitalizeFirst(r.descripcion().trim());
    String moneda = blank(r.monedaOrigen());
    moneda = moneda == null ? "ARS" : moneda.toUpperCase(Locale.ROOT);
    if (!Set.of("ARS", "USD").contains(moneda)) throw new BusinessException(400, "Moneda de trabajo inválida");
    if ("ARS".equals(moneda)) {
      BigDecimal originalPrice = money(r.precioUnitario());
      BigDecimal porcentaje = r.descuentoPorcentaje() == null
          ? percentageFromDiscount(originalPrice, money(r.descuento()))
          : r.descuentoPorcentaje().setScale(2, RoundingMode.HALF_UP);
      if (porcentaje.signum() < 0 || porcentaje.compareTo(new BigDecimal("100.00")) > 0) throw new BusinessException(400, "Descuento de línea inválido");
      BigDecimal originalDiscount = r.descuentoPorcentaje() == null
          ? money(r.descuento())
          : discountFromPercentage(originalPrice, porcentaje);
      if (originalDiscount.compareTo(originalPrice) > 0) throw new BusinessException(400, "Descuento de línea inválido");
      t.monedaOrigen = "ARS";
      t.precioOrigen = originalPrice;
      t.descuentoOrigen = originalDiscount;
      t.descuentoPorcentaje = porcentaje;
      t.precioAplicado = t.precioOrigen;
      t.descuento = t.descuentoOrigen;
      t.cotizacionUsd = null;
      t.referenciaCotizacion = null;
      t.fechaCotizacion = null;
    } else {
      if (r.precioOrigen() == null) throw new BusinessException(400, "Falta el importe original en dólares");
      String reference = blank(r.referenciaCotizacion());
      reference = reference == null ? null : reference.toUpperCase(Locale.ROOT);
      BigDecimal originalPrice = money(r.precioOrigen());
      BigDecimal porcentaje = r.descuentoPorcentaje() == null
          ? percentageFromDiscount(originalPrice, money(r.descuentoOrigen()))
          : r.descuentoPorcentaje().setScale(2, RoundingMode.HALF_UP);
      if (porcentaje.signum() < 0 || porcentaje.compareTo(new BigDecimal("100.00")) > 0) throw new BusinessException(400, "Descuento de línea inválido");
      BigDecimal originalDiscount = r.descuentoPorcentaje() == null
          ? money(r.descuentoOrigen())
          : discountFromPercentage(originalPrice, porcentaje);
      if (originalDiscount.compareTo(originalPrice) > 0) throw new BusinessException(400, "Descuento de línea inválido");
      boolean preserveSnapshot = existing && "USD".equals(t.monedaOrigen)
          && sameMoney(t.precioOrigen, originalPrice)
          && sameMoney(t.descuentoOrigen, originalDiscount)
          && Objects.equals(t.referenciaCotizacion, reference)
          && t.cotizacionUsd != null && t.fechaCotizacion != null;
      BigDecimal rate;
      if (preserveSnapshot) {
        rate = t.cotizacionUsd;
      } else {
        if (reference == null || !Set.of("OFICIAL", "BLUE", "MEP").contains(reference) || r.cotizacionUsd() == null || r.cotizacionUsd().signum() <= 0 || r.fechaCotizacion() == null) throw new BusinessException(400, "Falta una cotización USD válida");
        rate = r.cotizacionUsd().setScale(6, RoundingMode.HALF_UP);
        t.referenciaCotizacion = reference;
        t.fechaCotizacion = r.fechaCotizacion();
      }
      t.monedaOrigen = "USD";
      t.precioOrigen = originalPrice;
      t.descuentoOrigen = originalDiscount;
      t.descuentoPorcentaje = porcentaje;
      t.cotizacionUsd = rate;
      t.precioAplicado = money(originalPrice.multiply(rate));
      t.descuento = money(originalDiscount.multiply(rate));
    }
    t.subtotal = money(t.precioAplicado.subtract(t.descuento));
    if (t.subtotal.signum() < 0) throw new BusinessException(400, "Descuento de línea inválido");
    TrabajoState next = (r.estadoTrabajo() == null || r.estadoTrabajo().isBlank()) ? (existing ? t.estadoTrabajo : TrabajoState.PENDIENTE) : TrabajoState.of(r.estadoTrabajo());
    if (existing && next != t.estadoTrabajo && !validTrabajoTransition(t.estadoTrabajo, next)) throw new BusinessException(422, "Transición de trabajo inválida");
    t.estadoTrabajo = next;
    t.observacionTrabajo = blank(r.observacionTrabajo());
    if (t.estadoTrabajo == TrabajoState.REALIZADO) { if (t.completadoAt == null) t.completadoAt = Instant.now(); if (t.completadoPor == null) t.completadoPor = actorId(); }
    else { t.completadoAt = null; t.completadoPor = null; }
  }
  private static boolean sameMoney(BigDecimal left, BigDecimal right) { return left != null && right != null && left.compareTo(right) == 0; }
  private void recalc(Ficha e) {
    BigDecimal sum = e.trabajos.stream().filter(x -> x.estadoTrabajo != TrabajoState.CANCELADO).map(x -> x.subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal convertido = sum;
    sum = sum.subtract(e.descuentoGlobal);
    if (sum.signum() < 0) throw new BusinessException(400, "Descuento global inválido");
    List<FichaTrabajo> activos = e.trabajos.stream().filter(x -> x.estadoTrabajo != TrabajoState.CANCELADO).toList();
    if (e.cobroEnPesos || activos.stream().noneMatch(x -> "USD".equals(x.monedaOrigen))) {
      e.total = money(e.iva ? sum.multiply(new BigDecimal("1.21")) : sum);
      e.totalUsd = money(BigDecimal.ZERO);
      return;
    }
    // Dos cuentas: lo anotado en pesos y lo anotado en dólares. El descuento global se reparte en proporción.
    BigDecimal factor = convertido.signum() > 0 ? sum.divide(convertido, java.math.MathContext.DECIMAL64) : BigDecimal.ONE;
    if (e.iva) factor = factor.multiply(new BigDecimal("1.21"));
    BigDecimal pesos = BigDecimal.ZERO;
    BigDecimal dolares = BigDecimal.ZERO;
    for (FichaTrabajo x : activos) {
      if ("USD".equals(x.monedaOrigen)) dolares = dolares.add(x.precioOrigen.subtract(x.descuentoOrigen == null ? BigDecimal.ZERO : x.descuentoOrigen));
      else pesos = pesos.add(x.subtotal);
    }
    e.total = money(pesos.multiply(factor));
    e.totalUsd = money(dolares.multiply(factor));
  }
  private void assertCurrentOwner(Cliente c, Motovehiculo m) {
    PropietarioMoto owner = propietarioActual(m.id);
    if (owner == null || !owner.cliente.id.equals(c.id)) throw new BusinessException(422, "El cliente no es el propietario actual de la moto");
  }
  private void assertNoOpenFicha(UUID motoId, UUID excludedId) {
    Map<String,Object> ps = p(); ps.put("moto", motoId);
    String excluded = "";
    if (excludedId != null) { excluded = " and f.id <> :id"; ps.put("id", excludedId); }
    if (db.count("select count(f) from Ficha f where f.motovehiculo.id=:moto and f.deletedAt is null and f.estado not in (com.avianto.back.FichaState.ENTREGADA, com.avianto.back.FichaState.CANCELADA)" + excluded, ps) > 0) throw new BusinessException(409, "La moto ya tiene una ficha abierta");
  }
  private void requireAtLeastOneTrabajo(Ficha ficha) { if (ficha.trabajos.stream().noneMatch(t -> t.estadoTrabajo != TrabajoState.CANCELADO)) throw new BusinessException(400, "La ficha debe tener al menos un trabajo"); }
  private boolean validTrabajoTransition(TrabajoState current, TrabajoState next) { return (current == TrabajoState.PENDIENTE && (next == TrabajoState.REALIZADO || next == TrabajoState.CANCELADO)) || (current == TrabajoState.REALIZADO && (next == TrabajoState.PENDIENTE || next == TrabajoState.CANCELADO)); }
  private boolean fichaOperativaEnTaller(FichaState estado) { return estado != FichaState.ENTREGADA && estado != FichaState.CANCELADA; }
  private MotoState motoStateForFicha(FichaState estado) { return switch (estado) { case PENDIENTE -> MotoState.PENDIENTE; case EN_PROCESO -> MotoState.EN_PROCESO; case REVISION -> MotoState.REVISION; case TERMINADA -> MotoState.TERMINADA; case ENTREGADA, CANCELADA -> MotoState.ENTREGADA; }; }
  private void syncMotoAfterFichaCancellation(Ficha ficha) { ficha.motovehiculo.ingresada = true; ficha.motovehiculo.estadoOperativo = MotoState.INGRESADA_TALLER; touch(ficha.motovehiculo); }
  private boolean trabajosFinalizados(Ficha e) { return !e.trabajos.isEmpty() && e.trabajos.stream().allMatch(x -> x.estadoTrabajo == TrabajoState.REALIZADO || x.estadoTrabajo == TrabajoState.CANCELADO); }
  private FichaResponse ficha(Ficha e) {
    // Los trabajos quitados quedan en la base como CANCELADO (historial), pero no se muestran en ningún lado.
    List<FichaTrabajoResponse> lines = e.trabajos.stream().filter(t -> t.estadoTrabajo != TrabajoState.CANCELADO).map(t -> new FichaTrabajoResponse(t.id, t.descripcion, t.precioAplicado, t.descuento, t.subtotal, t.estadoTrabajo.label(), t.observacionTrabajo, t.completadoAt, t.completadoPor, t.monedaOrigen, t.precioOrigen, t.descuentoOrigen, t.cotizacionUsd, t.referenciaCotizacion, t.fechaCotizacion, t.descuentoPorcentaje)).toList();
    List<PhotoResponse> fotos = e.fotos.stream().map(f -> photo(e.id, f)).toList();
    BigDecimal cobrado = montoCobrado(e.pagos);
    return new FichaResponse(e.id, e.numero, e.cliente.id, e.motovehiculo.id, e.cliente.nombre, e.motovehiculo.marca.nombre + " " + e.motovehiculo.modelo, e.motovehiculo.patente, e.vencimiento, e.fechaIngreso, e.fechaEntregaEstimada, e.fechaEntregaReal, e.kilometrajeIngreso, e.observaciones, e.descuentoGlobal, e.iva, e.estado.label(), e.estadoPago.label(), e.total, cobrado, saldo(e.total, cobrado), e.createdAt, e.fechaCierre, lines, fotos, e.deletedAt != null, revisionContenido(e),
        money(e.totalUsd), montoCobrado(e.pagos, "USD"), saldo(e.totalUsd, montoCobrado(e.pagos, "USD")), e.cobroEnPesos);
  }
  // Huella de lo que se edita en el formulario. Si cambió desde que se abrió la ficha, guardar pisaría el trabajo de otra persona.
  // No incluye estado, pagos ni fotos: el formulario no los sobrescribe.
  static String revisionContenido(Ficha e) {
    StringBuilder s = new StringBuilder();
    huella(s, e.fechaIngreso, e.fechaEntregaEstimada, e.kilometrajeIngreso, e.vencimiento, e.observaciones, e.descuentoGlobal, e.iva);
    e.trabajos.stream().sorted(Comparator.comparing((FichaTrabajo t) -> t.id)).forEach(t ->
        huella(s, t.id, t.descripcion, t.monedaOrigen, t.precioOrigen, t.descuentoOrigen, t.descuentoPorcentaje, t.precioAplicado, t.estadoTrabajo, t.observacionTrabajo));
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.toString().getBytes(StandardCharsets.UTF_8))); }
    catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
  }
  private static void huella(StringBuilder s, Object... valores) {
    for (Object v : valores) {
      String texto = v == null ? "" : v instanceof BigDecimal n ? n.stripTrailingZeros().toPlainString() : v.toString();
      s.append(texto.length()).append(':').append(texto);
    }
  }
  public FichaResponse addTrabajo(UUID id, FichaTrabajoRequest r) { Ficha e = db.get(Ficha.class, id); assertEditable(e); applyTrabajo(e, r, null); recalc(e); recalcFichaPayment(e); audit("Fichas", "TRABAJO", e.numero); return ficha(e); }
  public FichaResponse updateTrabajo(UUID id, UUID trabajoId, FichaTrabajoRequest r) {
    Ficha e = db.get(Ficha.class, id); assertEditable(e);
    FichaTrabajo old = e.trabajos.stream().filter(x -> x.id.equals(trabajoId)).findFirst().orElseThrow(() -> new NotFoundException("El trabajo no existe"));
    copyTrabajo(old, r, true); recalc(e); recalcFichaPayment(e);
    audit("Fichas", "TRABAJO", e.numero); return ficha(e);
  }
  public void deleteTrabajo(UUID id, UUID trabajoId) {
    Ficha e = db.get(Ficha.class, id); assertEditable(e);
    FichaTrabajo target = e.trabajos.stream().filter(x -> x.id.equals(trabajoId)).findFirst().orElseThrow(() -> new NotFoundException("El trabajo no existe"));
    if (e.trabajos.stream().filter(x -> x.estadoTrabajo != TrabajoState.CANCELADO).count() <= 1) throw new BusinessException(409, "La ficha debe conservar al menos un trabajo");
    target.estadoTrabajo = TrabajoState.CANCELADO; recalc(e); recalcFichaPayment(e); audit("Fichas", "QUITAR TRABAJO", e.numero);
  }
  public FichaResponse trabajoState(UUID id, UUID trabajoId, StateRequest r) {
    Ficha e = db.get(Ficha.class, id);
    assertNotDeleted(e);
    assertNotFinalized(e);
    FichaTrabajo target = e.trabajos.stream().filter(x -> x.id.equals(trabajoId)).findFirst().orElseThrow(() -> new NotFoundException("El trabajo no existe"));
    TrabajoState next = TrabajoState.of(r.estado());
    if (target.estadoTrabajo == TrabajoState.CANCELADO || !validTrabajoTransition(target.estadoTrabajo, next)) throw new BusinessException(422, "Transición de trabajo inválida");
    target.estadoTrabajo = next;
    if (next == TrabajoState.REALIZADO) { target.completadoAt = Instant.now(); target.completadoPor = actorId(); }
    else { target.completadoAt = null; target.completadoPor = null; }
    if (next == TrabajoState.PENDIENTE && e.estado == FichaState.REVISION) { e.estado = FichaState.EN_PROCESO; e.motovehiculo.estadoOperativo = MotoState.EN_PROCESO; }
    audit("Fichas", "TRABAJO ESTADO", e.numero + " " + target.descripcion + " -> " + next.label());
    recalc(e); recalcFichaPayment(e);
    return ficha(e);
  }

  public FichaResponse markAllTrabajosDone(UUID fichaId) {
    AppUser usuario = actor();
    if (usuario == null || !Permisos.CODIGO_ADMINISTRACION.equals(usuario.rol.codigo)) throw new BusinessException(403, "Solo Administración puede marcar todos los trabajos a la vez");
    Ficha e = db.getForUpdate(Ficha.class, fichaId);
    assertNotDeleted(e);
    assertNotFinalized(e);
    requireAtLeastOneTrabajo(e);
    Instant completedAt = Instant.now();
    int completed = 0;
    for (FichaTrabajo trabajo : e.trabajos) {
      if (trabajo.estadoTrabajo != TrabajoState.PENDIENTE) continue;
      trabajo.estadoTrabajo = TrabajoState.REALIZADO;
      trabajo.completadoAt = completedAt;
      trabajo.completadoPor = usuario.id;
      completed++;
    }
    if (completed > 0 && e.estado == FichaState.PENDIENTE) {
      e.estado = FichaState.EN_PROCESO;
      e.motovehiculo.estadoOperativo = MotoState.EN_PROCESO;
    }
    if (completed > 0 && e.estado == FichaState.REVISION) {
      e.estado = FichaState.EN_PROCESO;
      e.motovehiculo.estadoOperativo = MotoState.EN_PROCESO;
    }
    audit("Fichas", "MARCAR TODOS LOS TRABAJOS", e.numero + "; completados=" + completed);
    recalc(e);
    recalcFichaPayment(e);
    return ficha(e);
  }

  private void recalcFichaPayment(Ficha ficha) {
    BigDecimal pesos = montoCobrado(ficha.pagos, "ARS");
    BigDecimal dolares = montoCobrado(ficha.pagos, "USD");
    if (pesos.compareTo(ficha.total) > 0) throw new BusinessException(409, "El total en pesos no puede ser menor que lo cobrado en pesos");
    if (dolares.compareTo(ficha.totalUsd) > 0) throw new BusinessException(409, "El total en dólares no puede ser menor que lo cobrado en dólares");
    ficha.estadoPago = estadoPago(ficha.total, pesos, ficha.totalUsd, dolares);
  }

  private BigDecimal montoCobrado(List<Pago> pagos) { return montoCobrado(pagos, "ARS"); }
  private BigDecimal montoCobrado(List<Pago> pagos, String moneda) { return money(pagos.stream().filter(pago -> pago.anuladoAt == null && moneda.equals(pago.moneda)).map(pago -> pago.monto).reduce(BigDecimal.ZERO, BigDecimal::add)); }
  private String monedaPago(PagoRegistroRequest request) {
    String moneda = blank(request.moneda());
    moneda = moneda == null ? "ARS" : moneda.toUpperCase(Locale.ROOT);
    if (!Set.of("ARS", "USD").contains(moneda)) throw new BusinessException(400, "Moneda de pago inválida");
    return moneda;
  }
  private String importeAuditado(Pago pago) { return ("USD".equals(pago.moneda) ? "US$ " : "") + pago.monto.toPlainString(); }
  private BigDecimal saldo(BigDecimal total, BigDecimal cobrado) { return money(total.subtract(cobrado)); }
  // Las dos cuentas (pesos y dólares) tienen que estar cubiertas para que el documento quede pagado.
  private PagoState estadoPago(BigDecimal total, BigDecimal pesos, BigDecimal totalUsd, BigDecimal dolares) {
    if (pesos.compareTo(total) > 0) throw new BusinessException(409, "El total en pesos no puede ser menor que lo cobrado en pesos");
    if (dolares.compareTo(totalUsd) > 0) throw new BusinessException(409, "El total en dólares no puede ser menor que lo cobrado en dólares");
    if (pesos.signum() == 0 && dolares.signum() == 0) return PagoState.NO_PAGADO;
    return pesos.compareTo(total) == 0 && dolares.compareTo(totalUsd) == 0 ? PagoState.PAGADO : PagoState.PARCIAL;
  }
  private void assertSinCobros(List<Pago> pagos, String message) { if (montoCobrado(pagos, "ARS").signum() > 0 || montoCobrado(pagos, "USD").signum() > 0) throw new BusinessException(409, message); }
  private Pago nuevoPago(PagoRegistroRequest request, BigDecimal total, BigDecimal cobrado) {
    LocalDate fecha = request.fecha() == null ? today() : request.fecha();
    if (fecha.isAfter(today())) throw new BusinessException(422, "La fecha del pago no puede ser futura");
    BigDecimal monto = money(request.monto());
    if (monto.signum() <= 0) throw new BusinessException(422, "El monto debe ser mayor a cero");
    if (monto.compareTo(saldo(total, cobrado)) > 0) throw new BusinessException(422, "El monto supera el saldo pendiente");
    Pago pago = new Pago(); pago.idempotencyKey = blank(request.idempotencyKey()); pago.monto = monto; pago.fecha = fecha; pago.medioPago = MedioPago.of(request.medioPago()); pago.moneda = monedaPago(request); pago.creadoPor = actor();
    return pago;
  }
  private Pago idempotentPayment(PagoRegistroRequest request, UUID fichaId, UUID repuestoId) {
    String key = blank(request.idempotencyKey());
    if (key == null) return null;
    Pago previous = db.one("select p from Pago p where p.idempotencyKey=:key", Pago.class, Map.of("key", key));
    if (previous == null) return null;
    boolean sameFicha = fichaId != null && previous.ficha != null && previous.ficha.id.equals(fichaId);
    boolean sameRepuesto = repuestoId != null && previous.repuestoPedido != null && previous.repuestoPedido.id.equals(repuestoId);
    if (!sameFicha && !sameRepuesto) throw new BusinessException(409, "La clave de idempotencia ya fue utilizada en otro documento");
    LocalDate date = request.fecha() == null ? today() : request.fecha();
    MedioPago method = MedioPago.of(request.medioPago());
    if (previous.monto == null || previous.monto.compareTo(money(request.monto())) != 0 || !Objects.equals(previous.fecha, date) || previous.medioPago != method || !previous.moneda.equals(monedaPago(request))) throw new BusinessException(409, "La clave de idempotencia ya fue utilizada con otros datos");
    return previous;
  }
  private Pago pagoDe(List<Pago> pagos, UUID pagoId) { return pagos.stream().filter(pago -> pago.id.equals(pagoId)).findFirst().orElseThrow(() -> new NotFoundException("El pago no existe")); }
  private void anularPago(Pago pago) { if (pago.anuladoAt != null) throw new BusinessException(409, "El pago ya fue anulado"); pago.anuladoAt = Instant.now(); pago.anuladoPor = actor(); }
  private PagoResponse pago(Pago pago) { return new PagoResponse(pago.id, pago.monto, pago.fecha, pago.medioPago == null ? null : pago.medioPago.label(), pago.anuladoAt != null, pago.anuladoAt, pago.moneda); }
  private List<PagoResponse> pagos(List<Pago> pagos) { return pagos.stream().sorted(Comparator.comparing((Pago pago) -> pago.fecha, Comparator.reverseOrder()).thenComparing(pago -> pago.createdAt, Comparator.reverseOrder())).map(this::pago).toList(); }

  // ---------- Fotos ----------
  public PhotoResponse createPhoto(UUID id, PhotoRequest r) {
    Ficha e = db.get(Ficha.class, id);
    assertEditable(e);
    byte[] data;
    try { data = Base64.getDecoder().decode(r.base64()); } catch (IllegalArgumentException ex) { throw new BusinessException(400, "base64 inválido"); }
    if (data.length > 5_000_000) throw new BusinessException(400, "Foto excede 5 MB");
    if (!"image/webp".equalsIgnoreCase(r.contentType()) || !webp(data)) throw new BusinessException(400, "La foto debe estar en formato WebP");
    String key = blank(r.idempotencyKey());
    if (key != null) {
      FichaFoto previous = db.one("select f from FichaFoto f where f.idempotencyKey=:key", FichaFoto.class, Map.of("key", key));
      if (previous != null) {
        if (!previous.ficha.id.equals(id)) throw new BusinessException(409, "La clave de idempotencia ya fue utilizada en otra ficha");
        String normalizedFilename = r.filename().replaceAll("[^a-zA-Z0-9._-]", "_").replaceFirst("(?i)\\.[^.]+$", "") + ".webp";
        if (!Objects.equals(previous.filename, normalizedFilename) || !Arrays.equals(previous.content, data)) throw new BusinessException(409, "La clave de idempotencia ya fue utilizada con otros datos");
        return photo(e.id, previous);
      }
    }
    FichaFoto f = new FichaFoto();
    f.ficha = e;
    f.filename = r.filename().replaceAll("[^a-zA-Z0-9._-]", "_").replaceFirst("(?i)\\.[^.]+$", "") + ".webp";
    f.contentType = "image/webp"; f.idempotencyKey = key; f.content = data;
    db.persist(f);
    audit("Fichas", "FOTO", "FichaFoto", f.id, null, f.filename, key, e.numero);
    return photo(e.id, f);
  }
  public FichaFoto photo(UUID fichaId, UUID photoId) {
    FichaFoto f = db.one("select f from FichaFoto f where f.ficha.id=:ficha and f.id=:photo", FichaFoto.class, Map.of("ficha", fichaId, "photo", photoId));
    if (f == null) throw new NotFoundException("Imagen inexistente");
    return f;
  }
  private static boolean webp(byte[] data) { return data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F' && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P'; }
  private PhotoResponse photo(UUID fichaId, FichaFoto f) { return new PhotoResponse(f.id, f.filename, f.contentType, f.createdAt, "/fichas/" + fichaId + "/fotos/" + f.id); }

  // ---------- Imagen de la moto (miniatura y versión completa, guardadas en base64) ----------
  static final int MAX_MINIATURA_BYTES = 100_000;
  static final int MAX_COMPLETA_BYTES = 600_000;
  private static final Set<String> IMAGEN_TIPOS = Set.of("image/webp", "image/jpeg", "image/png");
  private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
  public VehicleImageResponse setVehicleImage(UUID id, VehicleImageRequest r) {
    Motovehiculo moto = db.get(Motovehiculo.class, id);
    if (moto.deletedAt != null) throw new BusinessException(409, "La moto está eliminada");
    String type = r.contentType().toLowerCase(Locale.ROOT);
    if (!IMAGEN_TIPOS.contains(type)) throw new BusinessException(400, "La imagen debe estar en formato WebP, JPEG o PNG");
    byte[] miniatura = decodeImagen(r.miniaturaBase64(), type, MAX_MINIATURA_BYTES, "La miniatura");
    byte[] completa = decodeImagen(r.completaBase64(), type, MAX_COMPLETA_BYTES, "La imagen");
    MotovehiculoImagen imagen = imagenDe(id);
    boolean nueva = imagen == null;
    if (nueva) { imagen = new MotovehiculoImagen(); imagen.motovehiculoId = id; }
    imagen.filename = r.filename() == null ? "imagen" : r.filename().replaceAll("[^a-zA-Z0-9._-]", "_");
    imagen.contentType = type; imagen.width = r.width(); imagen.height = r.height();
    imagen.miniaturaBase64 = Base64.getEncoder().encodeToString(miniatura);
    imagen.completaBase64 = Base64.getEncoder().encodeToString(completa);
    imagen.updatedAt = Instant.now();
    if (nueva) db.persist(imagen);
    moto.imagenActualizadaAt = imagen.updatedAt; touch(moto);
    audit("Motovehículos", "IMAGEN", moto.patente);
    return new VehicleImageResponse(id, type, r.width(), r.height(), imagen.updatedAt);
  }
  public void deleteVehicleImage(UUID id) {
    Motovehiculo moto = db.get(Motovehiculo.class, id);
    MotovehiculoImagen imagen = imagenDe(id);
    if (imagen == null) return;
    db.remove(imagen);
    moto.imagenActualizadaAt = null; touch(moto);
    audit("Motovehículos", "QUITAR IMAGEN", moto.patente);
  }
  public VehicleImageFile vehicleImage(UUID id, String tamano) {
    db.get(Motovehiculo.class, id);
    MotovehiculoImagen imagen = imagenDe(id);
    if (imagen == null) throw new NotFoundException("La moto no tiene imagen");
    String base64 = "miniatura".equals(tamano) ? imagen.miniaturaBase64 : imagen.completaBase64;
    return new VehicleImageFile(imagen.contentType, Base64.getDecoder().decode(base64), imagen.updatedAt);
  }
  private MotovehiculoImagen imagenDe(UUID motoId) { return db.one("select i from MotovehiculoImagen i where i.motovehiculoId=:moto", MotovehiculoImagen.class, Map.of("moto", motoId)); }
  private static byte[] decodeImagen(String base64, String type, int maxBytes, String label) {
    byte[] data;
    try { data = Base64.getDecoder().decode(base64); } catch (IllegalArgumentException ex) { throw new BusinessException(400, "base64 inválido"); }
    if (data.length > maxBytes) throw new BusinessException(400, label + " supera el tamaño permitido");
    if (!coincideConTipo(data, type)) throw new BusinessException(400, label + " no coincide con el formato " + type);
    return data;
  }
  static boolean coincideConTipo(byte[] data, String type) {
    return switch (type) {
      case "image/jpeg" -> data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF;
      case "image/png" -> data.length >= PNG_SIGNATURE.length && Arrays.equals(Arrays.copyOf(data, PNG_SIGNATURE.length), PNG_SIGNATURE);
      case "image/webp" -> webp(data);
      default -> false;
    };
  }

  // ---------- Pedidos de repuestos (piezas y accesorios) ----------
  public PageResponse<RepuestoResponse> repuestos(String estado, String estadoPago, UUID motoId, UUID clienteId, String q, LocalDate desde, LocalDate hasta, boolean deleted, int page, int size, String sort, String dir) {
    Map<String,Object> ps = p();
    String w = " where 1=1" + active(deleted);
    if (estado != null && !estado.isBlank()) { w += " and e.estado=:s"; ps.put("s", RepuestoPedidoState.of(estado)); }
    if (estadoPago != null && !estadoPago.isBlank()) { w += " and e.estadoPago=:p"; ps.put("p", PagoState.of(estadoPago)); }
    if (motoId != null) { w += " and e.motovehiculo.id=:m"; ps.put("m", motoId); }
    if (clienteId != null) { w += " and e.cliente.id=:c"; ps.put("c", clienteId); }
    if (q != null && !q.isBlank()) { w += " and (" + SearchNormalizer.jpql("e.numero") + " like :q or " + SearchNormalizer.jpql("coalesce(e.proveedor,'')") + " like :q or " + SearchNormalizer.jpql("e.cliente.nombre") + " like :q or " + SearchNormalizer.jpql("e.motovehiculo.patente") + " like :q)"; ps.put("q", SearchNormalizer.likePattern(q)); }
    if (desde != null) { w += " and e.fecha>=:desde"; ps.put("desde", desde); }
    if (hasta != null) { w += " and e.fecha<=:hasta"; ps.put("hasta", hasta); }
    return page("from RepuestoPedido e join e.motovehiculo join e.cliente", w, "from RepuestoPedido e", ps, page, size, sortable(sort, Set.of("fecha", "createdAt", "total", "estado", "estadoPago"), "fecha"), dir, x -> repuesto((RepuestoPedido) x));
  }
  public RepuestoResponse repuesto(UUID id) { return repuesto(db.get(RepuestoPedido.class, id)); }
  public RepuestoResponse createRepuesto(RepuestoRequest r) {
    if (r.items() == null || r.items().isEmpty()) throw new BusinessException(400, "El pedido debe tener al menos un ítem");
    Motovehiculo m = db.get(Motovehiculo.class, r.motoVehiculoId());
    Cliente c = db.get(Cliente.class, r.clienteId());
    RepuestoPedido e = new RepuestoPedido();
    applyRepuestoLinks(e, m, c, r.fichaId());
    e.numero = "R-" + db.nextVal("repuesto_pedido_numero_seq");
    e.fecha = r.fecha() == null ? today() : r.fecha();
    if (e.fecha.isAfter(today())) throw new BusinessException(422, "La fecha del pedido no puede ser futura");
    e.proveedor = blank(r.proveedor());
    e.observaciones = blank(r.observaciones());
    for (RepuestoItemRequest ri : r.items()) applyRepuestoItem(e, ri, null);
    recalcRepuesto(e);
    db.persist(e);
    audit("Repuestos", "CREAR", e.numero);
    return repuesto(e);
  }
  public RepuestoResponse updateRepuesto(UUID id, RepuestoRequest r) {
    RepuestoPedido e = db.get(RepuestoPedido.class, id); assertRepuestoEditable(e);
    assertSinCobros(e.pagos, "El pedido tiene pagos registrados y no puede reasignarse");
    if (r.items() == null || r.items().isEmpty()) throw new BusinessException(400, "El pedido debe tener al menos un ítem");
    applyRepuestoLinks(e, db.get(Motovehiculo.class, r.motoVehiculoId()), db.get(Cliente.class, r.clienteId()), r.fichaId());
    e.fecha = r.fecha() == null ? today() : r.fecha();
    if (e.fecha.isAfter(today())) throw new BusinessException(422, "La fecha del pedido no puede ser futura");
    e.proveedor = blank(r.proveedor()); e.observaciones = blank(r.observaciones());
    replaceRepuestoItems(e, r.items());
    recalcRepuesto(e); recalcRepuestoPayment(e);
    audit("REPUESTOS", "EDITAR", e.numero);
    return repuesto(e);
  }
  public void deleteRepuesto(UUID id) { RepuestoPedido e = db.get(RepuestoPedido.class, id); assertRepuestoEditable(e); assertSinCobros(e.pagos, "El pedido tiene pagos registrados"); deleted(e); audit("REPUESTOS", "ELIMINAR", e.numero); }
  private void assertRepuestoEditable(RepuestoPedido e) { if (e.estado == RepuestoPedidoState.COMPLETADO || e.estado == RepuestoPedidoState.CANCELADO) throw new BusinessException(409, "El pedido ya finalizó"); }
  private void applyRepuestoLinks(RepuestoPedido e, Motovehiculo m, Cliente c, UUID fichaId) {
    if (!m.activo || !c.activo || m.deletedAt != null || c.deletedAt != null) throw new BusinessException(409, "Cliente o moto inactivo");
    requireTallerIngresada(m);
    assertCurrentOwner(c, m);
    Ficha ficha = fichaId == null ? null : db.get(Ficha.class, fichaId);
    if (ficha != null && (!ficha.motovehiculo.id.equals(m.id) || !ficha.cliente.id.equals(c.id))) throw new BusinessException(422, "La ficha no corresponde al cliente y la moto del pedido");
    assertValidFichaLink(ficha, m, "El pedido");
    e.motovehiculo = m; e.cliente = c; e.ficha = ficha;
  }
  private void applyRepuestoItem(RepuestoPedido e, RepuestoItemRequest r, UUID id) {
    RepuestoPedidoItem i = new RepuestoPedidoItem();
    if (id != null) i.id = id;
    i.pedido = e;
    if (r.fichaTrabajoId() != null) {
      if (e.ficha == null) throw new BusinessException(422, "Un ítem con trabajo requiere una ficha asociada");
      i.fichaTrabajo = db.get(FichaTrabajo.class, r.fichaTrabajoId());
      if (!i.fichaTrabajo.ficha.id.equals(e.ficha.id) || trabajoQuitadoSinVinculo(e, i.fichaTrabajo)) throw new BusinessException(422, "El trabajo no pertenece a una ficha válida del pedido");
    }
    i.descripcion = r.descripcion().trim(); i.tipo = r.tipo(); i.cantidad = r.cantidad() == null ? BigDecimal.ONE : r.cantidad(); i.precio = money(r.precio()); i.moneda = monedaItem(r.moneda(), "ARS");
    i.porcentajeGanancia = GANANCIA_REPUESTOS_PCT;
    fijarPrecios(i);
    i.estado = r.estado() == null || r.estado().isBlank() ? RepuestoItemState.PENDIENTE_DE_PEDIR : RepuestoItemState.of(r.estado());
    i.observaciones = blank(r.observaciones());
    e.items.add(i);
  }
  private void replaceRepuestoItems(RepuestoPedido e, List<RepuestoItemRequest> requests) {
    List<RepuestoPedidoItem> old = new ArrayList<>(e.items);
    Set<UUID> retained = new HashSet<>();
    for (RepuestoItemRequest request : requests) {
      RepuestoPedidoItem item = old.stream().filter(x -> !retained.contains(x.id) && (request.id() != null ? x.id.equals(request.id()) : Objects.equals(request.fichaTrabajoId(), x.fichaTrabajo == null ? null : x.fichaTrabajo.id) && x.descripcion.equalsIgnoreCase(request.descripcion().trim()))).findFirst().orElse(null);
      if (request.id() != null && item == null) throw new NotFoundException("El ítem no existe");
      if (item == null) { applyRepuestoItem(e, request, null); item = e.items.get(e.items.size() - 1); }
      else copyRepuestoItem(item, request);
      retained.add(item.id);
    }
    old.stream().filter(x -> !retained.contains(x.id) && x.estado != RepuestoItemState.CANCELADO).forEach(x -> x.estado = RepuestoItemState.CANCELADO);
  }
  // Sin moneda en la solicitud se conserva la del ítem (clientes anteriores a los pedidos en dólares).
  private String monedaItem(String solicitada, String actual) {
    String moneda = blank(solicitada);
    moneda = moneda == null ? actual : moneda.toUpperCase(Locale.ROOT);
    if (!Set.of("ARS", "USD").contains(moneda)) throw new BusinessException(400, "Moneda del ítem inválida");
    return moneda;
  }
  private void copyRepuestoItem(RepuestoPedidoItem item, RepuestoItemRequest r) {
    if (r.fichaTrabajoId() != null) {
      if (item.pedido.ficha == null) throw new BusinessException(422, "Un ítem con trabajo requiere una ficha asociada");
      FichaTrabajo trabajo = db.get(FichaTrabajo.class, r.fichaTrabajoId());
      if (!trabajo.ficha.id.equals(item.pedido.ficha.id) || trabajoQuitadoSinVinculo(item.pedido, trabajo)) throw new BusinessException(422, "El trabajo no pertenece a una ficha válida del pedido");
      item.fichaTrabajo = trabajo;
    } else item.fichaTrabajo = null;
    RepuestoItemState next = r.estado() == null || r.estado().isBlank() ? item.estado : RepuestoItemState.of(r.estado());
    if (next != item.estado && !validRepuestoItemTransition(item.estado, next)) throw new BusinessException(422, "Transición de ítem inválida");
    item.descripcion = r.descripcion().trim(); item.tipo = r.tipo(); item.cantidad = r.cantidad() == null ? BigDecimal.ONE : r.cantidad(); item.precio = money(r.precio()); item.moneda = monedaItem(r.moneda(), item.moneda); fijarPrecios(item); item.estado = next; item.observaciones = blank(r.observaciones());
  }
  // Un pedido que ya tenía un ítem ligado al trabajo se puede seguir guardando aunque el trabajo se haya quitado de la ficha.
  private boolean trabajoQuitadoSinVinculo(RepuestoPedido pedido, FichaTrabajo trabajo) { return trabajo.estadoTrabajo == TrabajoState.CANCELADO && pedido.items.stream().noneMatch(x -> x.fichaTrabajo != null && x.fichaTrabajo.id.equals(trabajo.id)); }
  private boolean validRepuestoItemTransition(RepuestoItemState current, RepuestoItemState next) { return (current == RepuestoItemState.PENDIENTE_DE_PEDIR && (next == RepuestoItemState.PEDIDO || next == RepuestoItemState.CANCELADO)) || (current == RepuestoItemState.PEDIDO && (next == RepuestoItemState.RECIBIDO || next == RepuestoItemState.CANCELADO)) || (current == RepuestoItemState.RECIBIDO && (next == RepuestoItemState.ENTREGADO || next == RepuestoItemState.CANCELADO)); }
  private void recalcRepuesto(RepuestoPedido e) { e.total = totalPedido(e, "ARS", false); e.totalUsd = totalPedido(e, "USD", false); }
  private BigDecimal totalPedido(RepuestoPedido e, String moneda, boolean costo) { return money(e.items.stream().filter(x -> x.estado != RepuestoItemState.CANCELADO && moneda.equals(x.moneda)).map(x -> costo ? x.subtotal : x.subtotalVenta).reduce(BigDecimal.ZERO, BigDecimal::add)); }
  private RepuestoResponse repuesto(RepuestoPedido e) {
    List<RepuestoItemResponse> items = e.items.stream().map(i -> new RepuestoItemResponse(i.id, i.fichaTrabajo == null ? null : i.fichaTrabajo.id, i.descripcion, i.tipo, i.cantidad, i.precio, i.precioVenta, i.porcentajeGanancia, i.subtotal, i.subtotalVenta, i.estado.label(), i.observaciones, i.moneda)).toList();
    BigDecimal cobrado = montoCobrado(e.pagos, "ARS");
    BigDecimal cobradoUsd = montoCobrado(e.pagos, "USD");
    return new RepuestoResponse(e.id, e.numero, e.motovehiculo.id, e.motovehiculo.patente, e.cliente.id, e.cliente.nombre, e.ficha == null ? null : e.ficha.id, e.fecha, e.estado.label(), e.estadoPago.label(), totalPedido(e, "ARS", true), e.total, cobrado, saldo(e.total, cobrado), e.proveedor, e.observaciones, items, e.createdAt, totalPedido(e, "USD", true), e.totalUsd, cobradoUsd, saldo(e.totalUsd, cobradoUsd));
  }
  public RepuestoResponse repuestoEstado(UUID id, StateRequest r) {
    RepuestoPedido e = db.get(RepuestoPedido.class, id); assertRepuestoEditable(e);
    RepuestoPedidoState next = RepuestoPedidoState.of(r.estado());
    if (next == RepuestoPedidoState.CANCELADO) { assertSinCobros(e.pagos, "El pedido tiene pagos registrados"); e.estado = next; }
    else if (next == RepuestoPedidoState.COMPLETADO && e.items.stream().allMatch(x -> x.estado == RepuestoItemState.ENTREGADO || x.estado == RepuestoItemState.CANCELADO)) e.estado = next;
    else throw new BusinessException(422, "Transición de pedido inválida");
    audit("REPUESTOS", "ESTADO", e.numero + " -> " + e.estado.label()); return repuesto(e);
  }
  public List<PagoResponse> repuestoPagos(UUID id) { return pagos(db.get(RepuestoPedido.class, id).pagos); }
  public PagoResponse registrarRepuestoPago(UUID id, PagoRegistroRequest r) {
    RepuestoPedido e = db.getForUpdate(RepuestoPedido.class, id);
    if (e.estado == RepuestoPedidoState.CANCELADO) throw new BusinessException(409, "No puede registrarse un pago en un pedido cancelado");
    Pago previous = idempotentPayment(r, null, e.id);
    if (previous != null) return pago(previous);
    String moneda = monedaPago(r);
    Pago pago = nuevoPago(r, "USD".equals(moneda) ? e.totalUsd : e.total, montoCobrado(e.pagos, moneda)); pago.repuestoPedido = e; e.pagos.add(pago); db.persist(pago); recalcRepuestoPayment(e);
    audit("REPUESTOS", "PAGO", "Pago", pago.id, null, pago.monto.toPlainString(), r.idempotencyKey(), e.numero + " " + pago.monto.toPlainString()); return pago(pago);
  }
  public PagoResponse anularRepuestoPago(UUID id, UUID pagoId) {
    RepuestoPedido e = db.getForUpdate(RepuestoPedido.class, id); Pago pago = pagoDe(e.pagos, pagoId);
    anularPago(pago); recalcRepuestoPayment(e); audit("REPUESTOS", "ANULAR PAGO", "Pago", pago.id, "activo", "anulado", null, e.numero + " " + pago.monto.toPlainString()); return pago(pago);
  }
  public RepuestoResponse repuestoItemEstado(UUID id, UUID itemId, StateRequest r) {
    RepuestoPedido e = db.get(RepuestoPedido.class, id); assertRepuestoEditable(e);
    RepuestoPedidoItem target = e.items.stream().filter(x -> x.id.equals(itemId)).findFirst().orElseThrow(() -> new NotFoundException("El ítem no existe"));
    RepuestoItemState next = RepuestoItemState.of(r.estado());
    if (target.estado == RepuestoItemState.ENTREGADO || target.estado == RepuestoItemState.CANCELADO || !validRepuestoItemTransition(target.estado, next)) throw new BusinessException(422, "Transición de ítem inválida");
    target.estado = next;
    audit("REPUESTOS", "ITEM ESTADO", e.numero + " " + target.descripcion + " -> " + next.label());
    if (next == RepuestoItemState.ENTREGADO && e.estado == RepuestoPedidoState.EN_CURSO && e.items.stream().allMatch(x -> x.estado == RepuestoItemState.ENTREGADO || x.estado == RepuestoItemState.CANCELADO)) e.estado = RepuestoPedidoState.COMPLETADO;
    recalcRepuesto(e);
    recalcRepuestoPayment(e);
    return repuesto(e);
  }

  /** Avanza el pedido completo: todos los ítems que están en el paso anterior pasan al indicado. */
  public RepuestoResponse repuestoItemsEstado(UUID id, StateRequest r) {
    RepuestoPedido e = db.get(RepuestoPedido.class, id); assertRepuestoEditable(e);
    RepuestoItemState next = RepuestoItemState.of(r.estado());
    List<RepuestoPedidoItem> targets = next == RepuestoItemState.CANCELADO ? List.of() : e.items.stream().filter(x -> validRepuestoItemTransition(x.estado, next)).toList();
    if (targets.isEmpty()) throw new BusinessException(422, "Transición de pedido inválida");
    targets.forEach(x -> x.estado = next);
    audit("REPUESTOS", "ESTADO ÍTEMS", e.numero + " -> " + next.label() + " (" + targets.size() + ")");
    if (next == RepuestoItemState.ENTREGADO && e.estado == RepuestoPedidoState.EN_CURSO && e.items.stream().allMatch(x -> x.estado == RepuestoItemState.ENTREGADO || x.estado == RepuestoItemState.CANCELADO)) e.estado = RepuestoPedidoState.COMPLETADO;
    recalcRepuesto(e);
    recalcRepuestoPayment(e);
    return repuesto(e);
  }

  private void recalcRepuestoPayment(RepuestoPedido pedido) {
    pedido.estadoPago = estadoPago(pedido.total, montoCobrado(pedido.pagos, "ARS"), pedido.totalUsd, montoCobrado(pedido.pagos, "USD"));
  }
  public RepuestoResponse updateRepuestoItem(UUID id, UUID itemId, RepuestoItemRequest r) {
    RepuestoPedido e = db.get(RepuestoPedido.class, id); assertRepuestoEditable(e);
    RepuestoPedidoItem old = e.items.stream().filter(x -> x.id.equals(itemId)).findFirst().orElseThrow(() -> new NotFoundException("El ítem no existe"));
    copyRepuestoItem(old, r); recalcRepuesto(e); recalcRepuestoPayment(e);
    audit("REPUESTOS", "ÍTEM", e.numero); return repuesto(e);
  }
  public void deleteRepuestoItem(UUID id, UUID itemId) {
    RepuestoPedido e = db.get(RepuestoPedido.class, id); assertRepuestoEditable(e);
    RepuestoPedidoItem target = e.items.stream().filter(x -> x.id.equals(itemId)).findFirst().orElseThrow(() -> new NotFoundException("El ítem no existe"));
    if (e.items.stream().filter(x -> x.estado != RepuestoItemState.CANCELADO).count() <= 1) throw new BusinessException(409, "El pedido debe conservar al menos un ítem");
    target.estado = RepuestoItemState.CANCELADO; recalcRepuesto(e); recalcRepuestoPayment(e); audit("REPUESTOS", "QUITAR ÍTEM", e.numero);
  }

  // ---------- Control de revisión (catálogo con categorías N:M) ----------
  public Categoria categoria(UUID id) { return db.get(Categoria.class, id); }
  public List<ControlResponse> controls(boolean includeDeleted) {
    return db.all("select e from ControlRevision e where 1=1" + active(includeDeleted) + " order by e.orden, e.nombre", ControlRevision.class, Map.of()).stream().map(this::control).toList();
  }
  public ControlResponse createControl(ControlRequest r) {
    ControlRevision e = new ControlRevision();
    e.nombre = r.nombre().trim(); e.descripcion = blank(r.descripcion());
    e.obligatorio = r.obligatorio() == null || r.obligatorio();
    e.orden = r.orden() == null ? (int) db.count("select count(c) from ControlRevision c where c.deletedAt is null", Map.of()) + 1 : r.orden();
    e.activo = r.activo() == null || r.activo();
    applyCategorias(e, r.categoriaIds());
    db.persist(e); audit("CONTROLES", "CREAR", e.nombre); return control(e);
  }
  public ControlResponse updateControl(UUID id, ControlRequest r) {
    ControlRevision e = db.get(ControlRevision.class, id);
    e.nombre = r.nombre().trim(); e.descripcion = blank(r.descripcion());
    if (r.obligatorio() != null) e.obligatorio = r.obligatorio();
    if (r.orden() != null) e.orden = r.orden();
    if (r.activo() != null) e.activo = r.activo();
    applyCategorias(e, r.categoriaIds());
    audit("CONTROLES", "EDITAR", e.nombre); return control(e);
  }
  public void deleteControl(UUID id) { ControlRevision e = db.get(ControlRevision.class, id); if (db.count("select count(r) from RevisionControl r where r.control.id=:id", Map.of("id", id)) > 0) throw new BusinessException(409, "El control ya se usa en revisiones"); deleted(e); audit("CONTROLES", "ELIMINAR", e.nombre); }
  private void applyCategorias(ControlRevision e, List<UUID> ids) {
    e.categorias.clear();
    if (ids != null) for (UUID cid : ids) e.categorias.add(db.get(Categoria.class, cid));
  }
  private ControlResponse control(ControlRevision e) {
    List<NamedResponse> cats = e.categorias.stream().map(c -> new NamedResponse(c.id, c.nombre, c.activo, c.createdAt, c.updatedAt)).toList();
    return new ControlResponse(e.id, e.nombre, e.descripcion, e.obligatorio, e.orden, e.activo, cats, e.createdAt, e.updatedAt);
  }

  // ---------- Revisión final de entrega ----------
  public RevisionResponse revision(UUID fichaId) {
    Ficha f = db.get(Ficha.class, fichaId);
    if (f.estado != FichaState.REVISION) throw new BusinessException(409, "La ficha debe estar en revisión");
    Revision r = db.one("SELECT r FROM Revision r WHERE r.ficha.id=:f and r.deletedAt is null", Revision.class, Map.of("f", f.id));
    if (r == null) throw new NotFoundException("La revisión todavía no fue inicializada");
    return revisionDto(r);
  }
  public RevisionResponse prepararRevision(UUID fichaId) {
    Ficha f = db.getForUpdate(Ficha.class, fichaId);
    assertNotDeleted(f);
    if (f.estado != FichaState.REVISION) throw new BusinessException(409, "La ficha debe estar en revisión");
    return revisionDto(findOrRestoreRevision(f));
  }
  public RevisionResponse updateControlEstado(UUID fichaId, UUID controlId, RevisionControlRequest r) {
    Revision rev = revisionEntity(fichaId);
    if (rev.estado == RevisionState.APROBADA) throw new BusinessException(409, "La revisión ya fue aprobada");
    RevisionControl c = rev.controles.stream().filter(x -> x.id.equals(controlId)).findFirst().orElseThrow(() -> new NotFoundException("El control no existe"));
    String state = blank(r.estado());
    if (state != null) c.estado = RevisionControlState.of(state);
    if (r.observacionPresent()) c.observacion = blank(r.observacion());
    if (r.correccionNecesariaPresent()) c.correccionNecesaria = blank(r.correccionNecesaria());
    if (c.estado != RevisionControlState.PENDIENTE) { c.revisadoPor = actor(); c.revisadoAt = Instant.now(); }
    audit("REVISION", "CONTROL", rev.ficha.numero + " " + c.control.nombre + " -> " + c.estado.label());
    return revisionDto(rev);
  }
  public RevisionResponse markAllControlsReviewed(UUID fichaId) {
    AppUser usuario = actor();
    if (usuario == null || !Permisos.CODIGO_ADMINISTRACION.equals(usuario.rol.codigo)) throw new BusinessException(403, "Solo Administración puede marcar todos los controles a la vez");
    Revision rev = revisionEntity(fichaId);
    if (rev.estado == RevisionState.APROBADA) throw new BusinessException(409, "La revisión ya fue aprobada");
    Instant revisadoAt = Instant.now();
    for (RevisionControl control : rev.controles) {
      if (control.estado == RevisionControlState.REVISADO) continue;
      control.estado = RevisionControlState.REVISADO;
      control.revisadoPor = usuario;
      control.revisadoAt = revisadoAt;
      audit("REVISION", "CONTROL", rev.ficha.numero + " " + control.control.nombre + " -> Revisado");
    }
    return revisionDto(rev);
  }
  public RevisionResponse aprobarRevision(UUID fichaId, RevisionAprobarRequest r) {
    Revision rev = revisionEntity(fichaId);
    if (rev.estado == RevisionState.APROBADA) throw new BusinessException(409, "La revisión ya fue aprobada");
    if (rev.ficha.estado != FichaState.REVISION || !trabajosFinalizados(rev.ficha)) throw new BusinessException(422, "La ficha debe tener todos los trabajos finalizados y estar en revisión");
    if (!r.forzada() && rev.controles.stream().anyMatch(c -> c.control.obligatorio && c.estado == RevisionControlState.PENDIENTE)) throw new BusinessException(422, "Faltan controles obligatorios por revisar");
    rev.estado = RevisionState.APROBADA; rev.aprobadoPor = actor(); rev.aprobadoAt = Instant.now(); rev.forzada = r.forzada(); rev.observacion = blank(r.observacion());
    Ficha f = rev.ficha;
    if (r.serviceIds() != null) for (UUID serviceId : new LinkedHashSet<>(r.serviceIds())) {
      ServiceMoto service = db.get(ServiceMoto.class, serviceId);
      if (!service.motovehiculo.id.equals(f.motovehiculo.id) || service.ficha != null) throw new BusinessException(422, "El service no puede asociarse a esta ficha");
      service.ficha = f;
    }
    f.estado = FichaState.TERMINADA;
    f.motovehiculo.estadoOperativo = MotoState.TERMINADA;
    audit("REVISION", "APROBAR", f.numero);
    return revisionDto(rev);
  }
  private Revision revisionEntity(UUID fichaId) {
    Ficha f = db.getForUpdate(Ficha.class, fichaId);
    assertNotDeleted(f);
    if (f.estado != FichaState.REVISION) throw new BusinessException(409, "La ficha debe estar en revisión");
    return findOrRestoreRevision(f);
  }
  private Revision findOrRestoreRevision(Ficha f) {
    Revision rev = db.one("SELECT r FROM Revision r WHERE r.ficha.id=:f", Revision.class, Map.of("f", f.id));
    if (rev == null) return createRevision(f);
    if (rev.deletedAt != null) { rev.deletedAt = null; rev.deletedBy = null; rev.estado = RevisionState.ABIERTA; rev.aprobadoPor = null; rev.aprobadoAt = null; rev.forzada = false; rev.observacion = null; }
    ensureRevisionControls(rev);
    return rev;
  }
  private Revision createRevision(Ficha f) {
    Revision rev = new Revision(); rev.ficha = f; db.persist(rev);
    ensureRevisionControls(rev);
    return rev;
  }
  private void ensureRevisionControls(Revision rev) {
    Set<UUID> existing = rev.controles.stream().map(x -> x.control.id).collect(Collectors.toSet());
    for (ControlRevision c : db.all("select c from ControlRevision c where c.deletedAt is null and c.activo=true order by c.orden", ControlRevision.class, Map.of())) {
      if (existing.contains(c.id)) continue;
      RevisionControl rc = new RevisionControl(); rc.revision = rev; rc.control = c; rev.controles.add(rc); db.persist(rc);
    }
  }
  private RevisionResponse revisionDto(Revision rev) {
    List<RevisionControlResponse> cs = rev.controles.stream().sorted(Comparator.comparingInt(x -> x.control.orden)).map(rc -> new RevisionControlResponse(rc.id, rc.control.id, rc.control.nombre, rc.control.categorias.stream().map(c -> c.nombre).collect(Collectors.joining(", ")), rc.control.obligatorio, rc.control.orden, rc.estado.label(), rc.observacion, rc.correccionNecesaria, rc.revisadoPor == null ? null : rc.revisadoPor.nombre, rc.revisadoAt)).toList();
    return new RevisionResponse(rev.id, rev.ficha.id, rev.ficha.numero, rev.estado.name(), rev.aprobadoPor == null ? null : rev.aprobadoPor.nombre, rev.aprobadoAt, rev.forzada, rev.observacion, cs);
  }

  // ---------- Configuración ----------
  public List<TrabajoCatalogoResponse> trabajos(String q, Boolean activo, boolean includeDeleted) {
    Map<String,Object> ps = p();
    String w = " where 1=1" + active(includeDeleted);
    if (q != null && !q.isBlank()) { w += " and " + SearchNormalizer.jpql("e.descripcion") + " like :q"; ps.put("q", SearchNormalizer.likePattern(q)); }
    if (activo != null) { w += " and e.activo=:activo"; ps.put("activo", activo); }
    return db.all("select e from TrabajoCatalogo e" + w + " order by e.descripcion", TrabajoCatalogo.class, ps).stream().map(this::trabajo).toList();
  }
  public List<TrabajoCatalogoResponse> trabajosAutocomplete(String q) {
    return db.list("select e from TrabajoCatalogo e where e.deletedAt is null and e.activo=true and " + SearchNormalizer.jpql("e.descripcion") + " like :q order by e.descripcion", TrabajoCatalogo.class, Map.of("q", SearchNormalizer.likePattern(q)), 0, 15).stream().map(this::trabajo).toList();
  }
  public List<TrabajoSugerenciaResponse> trabajosSugerencias() {
    String normalized = SearchNormalizer.jpql("t.descripcion");
    List<Tuple> matches = db.list(
        "select min(t.descripcion), count(distinct f.id), count(t.id) from FichaTrabajo t join t.ficha f where f.deletedAt is null and f.estado <> com.avianto.back.FichaState.CANCELADA and t.estadoTrabajo <> com.avianto.back.TrabajoState.CANCELADO group by " + normalized + " having count(distinct f.id) >= 3 order by count(distinct f.id) desc, min(t.descripcion)",
        Tuple.class, Map.of(), 0, 100);
    Set<String> known = db.all("select e from TrabajoCatalogo e where e.deletedAt is null", TrabajoCatalogo.class, Map.of()).stream()
        .map(e -> SearchNormalizer.normalize(e.descripcion)).collect(Collectors.toSet());
    return matches.stream()
        .map(row -> new TrabajoSugerenciaResponse(row.get(0, String.class), row.get(1, Long.class), row.get(2, Long.class)))
        .filter(suggestion -> !known.contains(SearchNormalizer.normalize(suggestion.descripcion())))
        .toList();
  }
  public TrabajoCatalogoResponse createTrabajo(TrabajoCatalogoRequest r) { TrabajoCatalogo e = new TrabajoCatalogo(); copy(r, e); db.persist(e); audit("Configuración", "CREAR TRABAJO", e.descripcion); return trabajo(e); }
  public TrabajoCatalogoResponse updateTrabajoCatalogo(UUID id, TrabajoCatalogoRequest r) {
    TrabajoCatalogo e = db.getForUpdate(TrabajoCatalogo.class, id);
    String descripcionAnterior = e.descripcion.trim();
    BigDecimal precioAnterior = money(e.precioBase);
    BigDecimal precioNuevo = money(r.precioBase());
    boolean precioCambiado = precioAnterior.compareTo(precioNuevo) != 0;
    TrabajoFichaAlcance alcance = r.alcanceFichas() == null ? TrabajoFichaAlcance.NO_MODIFICAR : r.alcanceFichas();
    long fichasActualizadas = 0;
    long trabajosActualizados = 0;

    if (precioCambiado && alcance == TrabajoFichaAlcance.FICHAS_VIGENTES) {
      // Pendiente, En proceso, En revisión y Terminada. Entregadas y canceladas nunca se modifican.
      Set<FichaState> estados = EnumSet.of(FichaState.PENDIENTE, FichaState.EN_PROCESO, FichaState.REVISION, FichaState.TERMINADA);
      List<Ficha> fichas = db.all(
          "select distinct f from Ficha f left join fetch f.trabajos where f.deletedAt is null and f.estado in :estados and f.id in (select t.ficha.id from FichaTrabajo t where lower(t.descripcion)=:descripcion)",
          Ficha.class,
          Map.of("estados", estados, "descripcion", descripcionAnterior.toLowerCase(Locale.ROOT)));
      for (Ficha ficha : fichas) {
        boolean actualizada = false;
        for (FichaTrabajo trabajo : ficha.trabajos) {
          if (!trabajo.descripcion.equalsIgnoreCase(descripcionAnterior) || "USD".equals(trabajo.monedaOrigen)) continue;
          BigDecimal subtotal = money(precioNuevo.subtract(money(trabajo.descuento)));
          if (subtotal.signum() < 0) throw new BusinessException(409, "El nuevo precio es menor que el descuento aplicado en al menos una ficha");
          trabajo.precioAplicado = precioNuevo;
          trabajo.subtotal = subtotal;
          trabajo.monedaOrigen = "ARS";
          trabajo.precioOrigen = precioNuevo;
          trabajo.descuentoOrigen = money(trabajo.descuento);
          // Se conserva el importe del descuento, así que el porcentaje se ajusta al precio nuevo.
          trabajo.descuentoPorcentaje = percentageFromDiscount(precioNuevo, money(trabajo.descuento));
          trabajo.cotizacionUsd = null;
          trabajo.referenciaCotizacion = null;
          trabajo.fechaCotizacion = null;
          trabajosActualizados++;
          actualizada = true;
        }
        if (actualizada) {
          recalc(ficha);
          recalcFichaPayment(ficha);
          fichasActualizadas++;
        }
      }
    }

    copy(r, e);
    String alcanceAuditoria = alcance.name();
    String detalle = e.descripcion + "; fichas=" + fichasActualizadas + "; trabajos=" + trabajosActualizados + (alcanceAuditoria.isBlank() ? "" : "; alcance=" + alcanceAuditoria);
    audit("Configuración", precioCambiado ? "ACTUALIZAR PRECIO" : "EDITAR TRABAJO", "Trabajo", e.id, precioAnterior.toPlainString(), precioNuevo.toPlainString(), alcanceAuditoria, detalle);
    return new TrabajoCatalogoResponse(e.id, e.descripcion, e.precioBase, e.activo, e.createdAt, e.updatedAt, fichasActualizadas, trabajosActualizados);
  }
  public void deleteTrabajoCatalogo(UUID id) { TrabajoCatalogo e = db.get(TrabajoCatalogo.class, id); deleted(e); audit("Configuración", "ELIMINAR TRABAJO", e.descripcion); }
  private static String capitalizeFirst(String text) {
    if (text.isEmpty()) return text;
    int first = text.codePointAt(0);
    return new StringBuilder().appendCodePoint(Character.toUpperCase(first)).append(text.substring(Character.charCount(first))).toString();
  }
  private void copy(TrabajoCatalogoRequest r, TrabajoCatalogo e) { e.descripcion = r.descripcion().trim(); e.precioBase = money(r.precioBase()); if (r.activo() != null) e.activo = r.activo(); }
  private TrabajoCatalogoResponse trabajo(TrabajoCatalogo e) { return new TrabajoCatalogoResponse(e.id, e.descripcion, e.precioBase, e.activo, e.createdAt, e.updatedAt); }
  public List<NamedResponse> brands(boolean includeDeleted) { return db.all("select e from MarcaMoto e where 1=1" + active(includeDeleted) + " order by e.nombre", MarcaMoto.class, Map.of()).stream().map(b -> new NamedResponse(b.id, b.nombre, b.activo, b.createdAt, b.updatedAt)).toList(); }
  public NamedResponse createBrand(NameRequest r) { MarcaMoto e = new MarcaMoto(); e.nombre = r.nombre().trim(); db.persist(e); audit("CONFIG", "MARCAS", e.nombre); return new NamedResponse(e.id, e.nombre, e.activo, e.createdAt, e.updatedAt); }
  public NamedResponse updateBrand(UUID id, NameRequest r) { MarcaMoto e = db.get(MarcaMoto.class, id); e.nombre = r.nombre().trim(); if (r.activo() != null) e.activo = r.activo(); audit("CONFIG", "MARCAS", e.nombre); return new NamedResponse(e.id, e.nombre, e.activo, e.createdAt, e.updatedAt); }
  public void deleteBrand(UUID id) { MarcaMoto e = db.get(MarcaMoto.class, id); if (db.count("select count(m) from Motovehiculo m where m.marca.id=:id and m.deletedAt is null", Map.of("id", id)) > 0) throw new BusinessException(409, "La marca está en uso por motos cargadas"); deleted(e); audit("CONFIG", "MARCAS", "eliminar"); }
  public List<NamedResponse> categorias(boolean includeDeleted) { return db.all("select e from Categoria e where 1=1" + active(includeDeleted) + " order by e.nombre", Categoria.class, Map.of()).stream().map(c -> new NamedResponse(c.id, c.nombre, c.activo, c.createdAt, c.updatedAt)).toList(); }
  public NamedResponse createCategoria(NameRequest r) { Categoria e = new Categoria(); e.nombre = r.nombre().trim(); db.persist(e); audit("CONFIG", "CATEGORÍAS", e.nombre); return new NamedResponse(e.id, e.nombre, e.activo, e.createdAt, e.updatedAt); }
  public NamedResponse updateCategoria(UUID id, NameRequest r) { Categoria e = db.get(Categoria.class, id); e.nombre = r.nombre().trim(); if (r.activo() != null) e.activo = r.activo(); audit("CONFIG", "CATEGORÍAS", e.nombre); return new NamedResponse(e.id, e.nombre, e.activo, e.createdAt, e.updatedAt); }
  public void deleteCategoria(UUID id) { Categoria e = db.get(Categoria.class, id); if (db.count("select count(c) from ControlRevision c join c.categorias cat where cat.id=:id", Map.of("id", id)) > 0) throw new BusinessException(409, "La categoría está en uso por controles"); deleted(e); audit("CONFIG", "CATEGORÍAS", "eliminar"); }
  public List<UserResponse> users(boolean includeDeleted) { return db.all("select e from AppUser e where 1=1" + active(includeDeleted) + " order by e.nombre", AppUser.class, Map.of()).stream().map(this::user).toList(); }
  public UserResponse user(AppUser e) { return new UserResponse(e.id, e.username, e.nombre, e.email, e.rol.codigo, e.rol.id, e.rol.nombre, e.rol.permisos.stream().sorted().toList(), e.activo, e.createdAt, e.updatedAt); }
  public UserResponse createUser(UserRequest r) {
    if (r.password() == null || r.password().isBlank()) throw new BusinessException(400, "La contraseña es obligatoria para crear usuarios");
    AppUser u = new AppUser(); u.username = r.username().trim().toLowerCase(); u.nombre = r.nombre().trim(); u.email = blank(r.email()); u.rol = rolActivo(r.rolId());
    u.activo = r.activo() == null || r.activo(); assertPuedeOtorgar(u.rol.permisos); u.passwordHash = encoder.encode(r.password());
    db.persist(u); audit("CONFIG", "USERS", u.username); return user(u);
  }
  public UserResponse updateUser(UUID id, UserRequest r) {
    AppUser u = db.get(AppUser.class, id);
    Rol nuevoRol = rolActivo(r.rolId());
    boolean removesLastAdmin = esAdministrador(u.rol) && (!esAdministrador(nuevoRol) || Boolean.FALSE.equals(r.activo())) && activeAdminCount() <= 1;
    if (removesLastAdmin) throw new BusinessException(409, "Debe existir al menos un administrador activo");
    assertPuedeOtorgar(u.rol.permisos); assertPuedeOtorgar(nuevoRol.permisos);
    boolean cierraSesiones = (r.password() != null && !r.password().isBlank()) || Boolean.FALSE.equals(r.activo());
    u.username = r.username().trim().toLowerCase(); u.nombre = r.nombre().trim(); u.email = blank(r.email()); u.rol = nuevoRol; if (r.activo() != null) u.activo = r.activo(); if (r.password() != null && !r.password().isBlank()) u.passwordHash = encoder.encode(r.password()); if (cierraSesiones) revocarSesiones(u.id); audit("CONFIG", "USERS", u.username); return user(u);
  }
  public void deleteUser(UUID id) { AppUser u = db.get(AppUser.class, id); if (u.id.equals(actorId())) throw new BusinessException(409, "No puede eliminarse a sí mismo"); if (esAdministrador(u.rol) && u.activo && activeAdminCount() <= 1) throw new BusinessException(409, "No puede eliminarse el último administrador activo"); assertPuedeOtorgar(u.rol.permisos); revocarSesiones(u.id); deleted(u); audit("CONFIG", "USERS", "eliminar"); }
  // Nadie puede dar (ni tocar a quien tenga) permisos que no tiene; Administración no tiene límite.
  private void assertPuedeOtorgar(Set<String> permisos) {
    AppUser usuario = actor();
    if (usuario != null && usuario.rol != null && (esAdministrador(usuario.rol) || usuario.rol.permisos.containsAll(permisos))) return;
    throw new BusinessException(403, "No podés asignar ni modificar permisos que tu rol no tiene");
  }
  private void revocarSesiones(UUID userId) {
    Instant ahora = Instant.now();
    db.all("select t from RefreshToken t where t.user.id=:id and t.revokedAt is null", RefreshToken.class, Map.of("id", userId)).forEach(t -> t.revokedAt = ahora);
  }
  private long activeAdminCount() { return db.count("select count(u) from AppUser u where u.rol.codigo=:codigo and u.activo=true and u.deletedAt is null", Map.of("codigo", Permisos.CODIGO_ADMINISTRACION)); }
  private boolean esAdministrador(Rol rol) { return Permisos.CODIGO_ADMINISTRACION.equals(rol.codigo); }
  private Rol rolActivo(UUID id) { Rol rol = db.get(Rol.class, id); if (rol.deletedAt != null) throw new BusinessException(422, "El rol no existe o fue eliminado"); return rol; }

  // ---------- Roles y permisos ----------
  public List<PermisoModuloResponse> permisosCatalogo() {
    return Permisos.CATALOGO.stream().map(m -> new PermisoModuloResponse(m.id(), m.nombre(), m.permisos().stream().map(x -> new PermisoItemResponse(x.codigo(), x.etiqueta())).toList())).toList();
  }
  public List<RolResponse> roles(boolean includeDeleted) {
    return db.all("select r from Rol r where 1=1" + (includeDeleted ? "" : " and r.deletedAt is null") + " order by r.nombre", Rol.class, Map.of()).stream().map(this::rol).toList();
  }
  private RolResponse rol(Rol e) {
    long usuarios = db.count("select count(u) from AppUser u where u.rol.id=:rol and u.deletedAt is null", Map.of("rol", e.id));
    return new RolResponse(e.id, e.codigo, e.nombre, e.descripcion, e.sistema, !esAdministrador(e), usuarios, e.permisos.stream().sorted().toList(), e.updatedAt);
  }
  public RolResponse createRol(RolRequest r) {
    Rol e = new Rol();
    e.codigo = "PERSONALIZADO_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    e.nombre = validarNombreRol(r.nombre(), null); e.descripcion = blank(r.descripcion()); e.sistema = false;
    Set<String> permisos = validarPermisos(r.permisos()); assertPuedeOtorgar(permisos);
    e.permisos.addAll(permisos);
    db.persist(e); audit("ROLES", "CREAR", e.nombre); return rol(e);
  }
  public RolResponse updateRol(UUID id, RolRequest r) {
    Rol e = db.get(Rol.class, id);
    if (e.deletedAt != null) throw new NotFoundException("El rol no existe");
    if (esAdministrador(e)) throw new BusinessException(409, "El rol Administración no se puede modificar");
    e.nombre = validarNombreRol(r.nombre(), e.id); e.descripcion = blank(r.descripcion());
    Set<String> permisos = validarPermisos(r.permisos());
    assertPuedeOtorgar(e.permisos); assertPuedeOtorgar(permisos);
    e.permisos.clear(); e.permisos.addAll(permisos);
    audit("ROLES", "EDITAR", e.nombre); return rol(e);
  }
  public void deleteRol(UUID id) {
    Rol e = db.get(Rol.class, id);
    if (esAdministrador(e) || e.sistema) throw new BusinessException(409, "Los roles de sistema no se pueden eliminar");
    if (db.count("select count(u) from AppUser u where u.rol.id=:rol and u.deletedAt is null", Map.of("rol", e.id)) > 0) throw new BusinessException(409, "Hay usuarios con este rol. Asignales otro rol antes de eliminarlo");
    assertPuedeOtorgar(e.permisos);
    deleted(e); audit("ROLES", "ELIMINAR", e.nombre);
  }
  private String validarNombreRol(String nombre, UUID excluir) {
    String limpio = nombre == null ? "" : nombre.trim();
    if (limpio.isEmpty()) throw new BusinessException(400, "El nombre del rol es obligatorio");
    long repetidos = excluir == null
        ? db.count("select count(r) from Rol r where lower(r.nombre)=:nombre and r.deletedAt is null", Map.of("nombre", limpio.toLowerCase()))
        : db.count("select count(r) from Rol r where lower(r.nombre)=:nombre and r.deletedAt is null and r.id<>:id", Map.of("nombre", limpio.toLowerCase(), "id", excluir));
    if (repetidos > 0) throw new BusinessException(409, "Ya existe un rol con ese nombre");
    return limpio;
  }
  private Set<String> validarPermisos(List<String> permisos) {
    Set<String> set = new LinkedHashSet<>(permisos == null ? List.of() : permisos);
    for (String codigo : set) if (!Permisos.esValido(codigo)) throw new BusinessException(400, "Permiso desconocido: " + codigo);
    if (set.contains("fichas.marcar_trabajos")) throw new BusinessException(403, "El permiso de marcar todos los trabajos queda reservado a Administración");
    return set;
  }

  // ---------- Auditoría / reportes / dashboard ----------
  public PageResponse<AuditResponse> audits(String q, UUID registrarId, String modulo, String accion, Instant desde, Instant hasta, int page, int size) {
    Map<String,Object> ps = p();
    String w = " where 1=1";
    if (q != null && !q.isBlank()) { w += " and (" + SearchNormalizer.jpql("e.descripcion") + " like :q or " + SearchNormalizer.jpql("e.accion") + " like :q)"; ps.put("q", SearchNormalizer.likePattern(q)); }
    if (registrarId != null) { w += " and e.usuario.id=:u"; ps.put("u", registrarId); }
    if (modulo != null && !modulo.isBlank()) { w += " and " + SearchNormalizer.jpql("e.modulo") + " like :mod"; ps.put("mod", SearchNormalizer.likePattern(modulo)); }
    if (accion != null && !accion.isBlank()) { w += " and " + SearchNormalizer.jpql("e.accion") + " like :act"; ps.put("act", SearchNormalizer.likePattern(accion)); }
    if (desde != null) { w += " and e.fecha>=:desde"; ps.put("desde", desde); }
    if (hasta != null) { w += " and e.fecha<=:hasta"; ps.put("hasta", hasta); }
    return page("from Auditoria e", w, "from Auditoria e", ps, page, size, "fecha", "DESC", x -> { Auditoria a = (Auditoria) x; return new AuditResponse(a.id, a.fecha, a.usuario == null ? null : a.usuario.nombre, a.modulo, a.accion, a.descripcion, a.entidad, a.entidadId, a.antes, a.despues, a.motivo, a.correlationId); });
  }
  private BigDecimal suma(String jpql, Map<String,Object> ps) { return money(db.one(jpql, BigDecimal.class, ps)); }
  private static final class BillingMonth {
    BigDecimal fichasUsd = BigDecimal.ZERO, fichas = BigDecimal.ZERO;
    BigDecimal repuestosCosto = BigDecimal.ZERO, repuestosVenta = BigDecimal.ZERO;
    BigDecimal accesoriosCosto = BigDecimal.ZERO, accesoriosVenta = BigDecimal.ZERO;
    BigDecimal sinFichaCosto = BigDecimal.ZERO, sinFichaVenta = BigDecimal.ZERO;
    BigDecimal repuestosCostoUsd = BigDecimal.ZERO, repuestosVentaUsd = BigDecimal.ZERO;
    BigDecimal accesoriosCostoUsd = BigDecimal.ZERO, accesoriosVentaUsd = BigDecimal.ZERO;
    BigDecimal sinFichaCostoUsd = BigDecimal.ZERO, sinFichaVentaUsd = BigDecimal.ZERO;
  }
  private static YearMonth mesDe(LocalDate fecha, Instant creado) { return YearMonth.from(fecha != null ? fecha : creado.atZone(ARGENTINA).toLocalDate()); }
  public List<BillingMonthResponse> billing() {
    Map<YearMonth, BillingMonth> acc = new TreeMap<>();
    for (Ficha f : db.all("select e from Ficha e where e.deletedAt is null and e.estado <> com.avianto.back.FichaState.CANCELADA", Ficha.class, Map.of())) {
      BillingMonth mes = acc.computeIfAbsent(mesDe(f.fechaIngreso, f.createdAt), k -> new BillingMonth());
      mes.fichas = mes.fichas.add(money(f.total));
      mes.fichasUsd = mes.fichasUsd.add(money(f.totalUsd));
    }
    for (RepuestoPedido p : db.all("select e from RepuestoPedido e where e.deletedAt is null and e.estado <> com.avianto.back.RepuestoPedidoState.CANCELADO", RepuestoPedido.class, Map.of())) {
      boolean conFicha = p.ficha != null;
      if (conFicha && p.ficha.estado == FichaState.CANCELADA) continue;
      BillingMonth mes = acc.computeIfAbsent(conFicha ? mesDe(p.ficha.fechaIngreso, p.ficha.createdAt) : mesDe(p.fecha, p.createdAt), k -> new BillingMonth());
      for (RepuestoPedidoItem i : p.items) {
        if (i.estado == RepuestoItemState.CANCELADO) continue;
        if ("USD".equals(i.moneda)) {
          if (!conFicha) {
            mes.sinFichaCostoUsd = mes.sinFichaCostoUsd.add(i.subtotal);
            mes.sinFichaVentaUsd = mes.sinFichaVentaUsd.add(i.subtotalVenta);
          } else if (i.tipo == RepuestoCategoria.ACCESORIO) {
            mes.accesoriosCostoUsd = mes.accesoriosCostoUsd.add(i.subtotal);
            mes.accesoriosVentaUsd = mes.accesoriosVentaUsd.add(i.subtotalVenta);
          } else {
            mes.repuestosCostoUsd = mes.repuestosCostoUsd.add(i.subtotal);
            mes.repuestosVentaUsd = mes.repuestosVentaUsd.add(i.subtotalVenta);
          }
        } else if (!conFicha) {
          mes.sinFichaCosto = mes.sinFichaCosto.add(i.subtotal);
          mes.sinFichaVenta = mes.sinFichaVenta.add(i.subtotalVenta);
        } else if (i.tipo == RepuestoCategoria.ACCESORIO) {
          mes.accesoriosCosto = mes.accesoriosCosto.add(i.subtotal);
          mes.accesoriosVenta = mes.accesoriosVenta.add(i.subtotalVenta);
        } else {
          mes.repuestosCosto = mes.repuestosCosto.add(i.subtotal);
          mes.repuestosVenta = mes.repuestosVenta.add(i.subtotalVenta);
        }
      }
    }
    return acc.entrySet().stream().map(e -> {
      BillingMonth m = e.getValue();
      return new BillingMonthResponse(e.getKey().toString(), money(m.fichas),
          money(m.repuestosCosto), money(m.repuestosVenta), money(m.repuestosVenta.subtract(m.repuestosCosto)),
          money(m.accesoriosCosto), money(m.accesoriosVenta), money(m.accesoriosVenta.subtract(m.accesoriosCosto)),
          money(m.sinFichaVenta), money(m.sinFichaCosto), money(m.fichasUsd),
          money(m.repuestosCostoUsd), money(m.repuestosVentaUsd), money(m.accesoriosCostoUsd), money(m.accesoriosVentaUsd), money(m.sinFichaVentaUsd), money(m.sinFichaCostoUsd));
    }).toList();
  }
  public DashboardResponse dashboard(LocalDate fechaDesde, LocalDate fechaHasta) {
    LocalDate hasta = fechaHasta == null ? today() : fechaHasta;
    LocalDate desde = fechaDesde == null ? today().minusDays(30) : fechaDesde;
    if (desde.isAfter(hasta)) throw new BusinessException(400, "Rango de fechas inválido");
    Map<String,Object> ps = Map.of("desde", desde, "hasta", hasta);
    String wFicha = " WHERE e.deletedAt IS NULL AND e.fechaIngreso BETWEEN :desde AND :hasta";
    long fichas = db.count("SELECT COUNT(e) FROM Ficha e" + wFicha, ps);
    List<DashboardOrderResponse> recientes = db.list("SELECT e FROM Ficha e" + wFicha + " ORDER BY e.fechaIngreso DESC, e.createdAt DESC", Ficha.class, ps, 0, 12).stream().map(e -> new DashboardOrderResponse(e.id, e.numero, e.cliente.nombre, e.motovehiculo.marca.nombre + " " + e.motovehiculo.modelo, e.estado.label(), e.total, e.createdAt, e.totalUsd)).toList();
    return new DashboardResponse(desde, hasta, fichas, recientes);
  }
  public TallerResponse taller() {
    Map<String, List<TallerMotoResponse>> buckets = new LinkedHashMap<>();
    List<String> states = List.of("Ingresada Taller", "Pendiente", "En proceso", "En revisión", "Terminada", "Entregada");
    states.forEach(state -> buckets.put(state, new ArrayList<>()));
    for (Motovehiculo moto : db.all("select e from Motovehiculo e join e.marca where e.deletedAt is null and e.activo=true and e.seccion = com.avianto.back.MotoSection.TALLER", Motovehiculo.class, Map.of())) {
      Ficha ficha = db.one("select f from Ficha f where f.motovehiculo.id=:moto and f.deletedAt is null and f.estado <> com.avianto.back.FichaState.CANCELADA order by f.fechaIngreso desc nulls last, f.createdAt desc", Ficha.class, Map.of("moto", moto.id));
      String state = estadoMoto(moto);
      if (!buckets.containsKey(state)) state = moto.ingresada ? "Ingresada Taller" : "Entregada";
      buckets.get(state).add(new TallerMotoResponse(moto.id, moto.patente, moto.marca.nombre + " " + moto.modelo, propietarioActual(moto.id) == null ? null : propietarioActual(moto.id).cliente.nombre, moto.kilometraje, ficha == null ? null : ficha.id, ficha == null ? null : ficha.numero, state, ficha == null ? null : ficha.fechaIngreso, moto.imagenActualizadaAt, moto.anio));
    }
    List<TallerEstadoResponse> estados = buckets.entrySet().stream().map(entry -> new TallerEstadoResponse(entry.getKey(), entry.getValue())).toList();
    return new TallerResponse(estados);
  }
  public DashboardFichasResponse dashboardFichas() {
    Map<FichaState, List<DashboardFichaResponse>> buckets = new EnumMap<>(FichaState.class);
    for (Ficha f : db.all("select f from Ficha f where f.deletedAt is null order by f.fechaIngreso desc nulls last, f.createdAt desc", Ficha.class, Map.of())) {
      buckets.computeIfAbsent(f.estado, k -> new ArrayList<>()).add(new DashboardFichaResponse(f.id, f.numero, f.cliente.nombre, f.motovehiculo.marca.nombre + " " + f.motovehiculo.modelo, f.motovehiculo.patente, f.estado.label(), f.total, f.fechaIngreso, f.motovehiculo.id, f.motovehiculo.imagenActualizadaAt, f.motovehiculo.anio, f.totalUsd));
    }
    List<DashboardFichaEstadoResponse> estados = Arrays.stream(FichaState.values()).map(s -> new DashboardFichaEstadoResponse(s.label(), buckets.getOrDefault(s, List.of()))).toList();
    return new DashboardFichasResponse(estados);
  }
  public VentaResponse ventas() {
    Map<String, List<VentaMotoResponse>> buckets = new LinkedHashMap<>();
    List<String> states = List.of("En venta", "Transferencia en proceso", "Vendida");
    states.forEach(state -> buckets.put(state, new ArrayList<>()));
    for (Motovehiculo moto : db.all("select e from Motovehiculo e join e.marca where e.deletedAt is null and e.activo=true and e.seccion = com.avianto.back.MotoSection.VENTA", Motovehiculo.class, Map.of())) {
      String state = estadoMoto(moto);
      if (!buckets.containsKey(state)) continue;
      PropietarioMoto owner = propietarioActual(moto.id);
      buckets.get(state).add(new VentaMotoResponse(moto.id, moto.patente, moto.marca.nombre + " " + moto.modelo, owner == null ? null : owner.cliente.nombre, moto.kilometraje, state, null, moto.imagenActualizadaAt, moto.anio));
    }
    return new VentaResponse(buckets.entrySet().stream().map(entry -> new VentaEstadoResponse(entry.getKey(), entry.getValue())).toList());
  }
}
