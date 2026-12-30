package com.avianto.back;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AccountSecurityTest {
  private final DataRepository db = mock(DataRepository.class);
  private final ApiService api = spy(new ApiService(db, mock(PasswordEncoder.class), mock(ExchangeRateService.class)));

  private Rol rol(String codigo, String... permisos) {
    Rol r = new Rol(); r.id = UUID.randomUUID(); r.codigo = codigo; r.nombre = codigo; r.permisos.addAll(List.of(permisos));
    when(db.get(Rol.class, r.id)).thenReturn(r);
    return r;
  }
  private AppUser user(Rol rol) {
    AppUser u = new AppUser(); u.id = UUID.randomUUID(); u.rol = rol; u.username = "u"; u.nombre = "U";
    when(db.get(AppUser.class, u.id)).thenReturn(u);
    return u;
  }

  @Test
  void rolSinAdministracionNoPuedeEscalarPrivilegios() {
    Rol gestor = rol("GESTOR", "usuarios.editar", "usuarios.crear", "roles.editar");
    Rol admin = rol(Permisos.CODIGO_ADMINISTRACION, "usuarios.editar", "auditoria.ver");
    AppUser yo = user(gestor);
    AppUser jefa = user(admin);
    doReturn(yo).when(api).actor();
    when(db.count(anyString(), anyMap())).thenReturn(2L);

    var subirme = new ApiDtos.UserRequest("u", "U", null, admin.id, true, null);
    assertEquals(403, assertThrows(BusinessException.class, () -> api.updateUser(yo.id, subirme)).status);
    var cambiarClaveAdmin = new ApiDtos.UserRequest("j", "J", null, admin.id, true, "otra-clave-larga");
    assertEquals(403, assertThrows(BusinessException.class, () -> api.updateUser(jefa.id, cambiarClaveAdmin)).status);
    assertEquals(403, assertThrows(BusinessException.class, () -> api.createUser(new ApiDtos.UserRequest("n", "N", null, admin.id, true, "clave-larga-1"))).status);
  }

  @Test
  void cambiarLaClaveRevocaLasSesiones() {
    Rol admin = rol(Permisos.CODIGO_ADMINISTRACION, "usuarios.editar");
    AppUser yo = user(admin);
    AppUser otro = user(rol("OPERARIO", "fichas.ver"));
    doReturn(yo).when(api).actor();
    RefreshToken token = new RefreshToken();
    when(db.all(contains("RefreshToken"), eq(RefreshToken.class), anyMap())).thenReturn(List.of(token));

    api.updateUser(otro.id, new ApiDtos.UserRequest("o", "O", null, otro.rol.id, true, null));
    assertNull(token.revokedAt);
    api.updateUser(otro.id, new ApiDtos.UserRequest("o", "O", null, otro.rol.id, true, "clave-nueva-123"));
    assertNotNull(token.revokedAt);
  }

  @Test
  void laIpDeCloudflareSoloSeCreeSiVieneDeCloudflare() {
    assertEquals("190.1.2.3", ClientIp.of("172.68.10.1", "190.1.2.3"));
    assertEquals("190.1.2.3", ClientIp.of("2606:4700::1111", " 190.1.2.3 "));
    assertEquals("8.8.8.8", ClientIp.of("8.8.8.8", "190.1.2.3"));
    assertEquals("172.68.10.1", ClientIp.of("172.68.10.1", null));
    assertEquals("desconocido", ClientIp.of("desconocido", "190.1.2.3"));
  }

  @Test
  void loginSeBloqueaTrasCincoFallosYSeLiberaSolo() {
    AtomicLong nanos = new AtomicLong();
    LoginThrottle throttle = new LoginThrottle(nanos::get);
    for (int i = 0; i < LoginThrottle.MAX_PER_USER; i++) {
      assertEquals(401, assertThrows(BusinessException.class, () -> throttle.attempt("avril", "1.1.1.1", () -> { throw new BusinessException(401, "no"); })).status);
    }
    assertEquals(429, assertThrows(BusinessException.class, () -> throttle.attempt(" AVRIL ", "1.1.1.1", () -> "ok")).status);
    assertEquals("ok", throttle.attempt("avril", "2.2.2.2", () -> "ok"));
    nanos.addAndGet(Duration.ofMinutes(16).toNanos());
    assertEquals("ok", throttle.attempt("avril", "1.1.1.1", () -> "ok"));
  }
}
