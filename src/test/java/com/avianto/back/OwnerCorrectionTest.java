package com.avianto.back;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class OwnerCorrectionTest {
  private final DataRepository db = mock(DataRepository.class);
  private final ApiService api = new ApiService(db, mock(PasswordEncoder.class), mock(ExchangeRateService.class));
  private final Motovehiculo moto = new Motovehiculo();
  private final MarcaMoto marca = new MarcaMoto();
  private final Cliente equivocado = cliente("Gaspar duplicado"), correcto = cliente("Gaspar");
  private final PropietarioMoto actual = new PropietarioMoto();

  @BeforeEach
  void setUp() {
    marca.nombre = "Honda"; marca.activo = true;
    moto.marca = marca; moto.modelo = "Wave"; moto.patente = "A001AAA";
    actual.motovehiculo = moto; actual.cliente = equivocado;
    when(db.get(Motovehiculo.class, moto.id)).thenReturn(moto);
    when(db.get(MarcaMoto.class, marca.id)).thenReturn(marca);
    when(db.get(Cliente.class, correcto.id)).thenReturn(correcto);
    when(db.one(contains("from PropietarioMoto"), eq(PropietarioMoto.class), anyMap())).thenReturn(actual);
  }

  @Test
  void editingTheOwnerMovesTheCurrentPeriodAndItsRecordsWithoutATransfer() {
    Ficha ficha = new Ficha(); ficha.cliente = equivocado;
    RepuestoPedido pedido = new RepuestoPedido(); pedido.cliente = equivocado;
    VentaFicha venta = new VentaFicha(); venta.vendedor = equivocado;
    when(db.all(contains("from Ficha "), eq(Ficha.class), anyMap())).thenReturn(List.of(ficha));
    when(db.all(contains("from RepuestoPedido"), eq(RepuestoPedido.class), anyMap())).thenReturn(List.of(pedido));
    when(db.all(contains("from VentaFicha"), eq(VentaFicha.class), anyMap())).thenReturn(List.of(venta));

    var response = api.updateMotorcycle(moto.id, request(correcto.id));

    assertEquals(correcto.id, response.propietarioId());
    assertSame(correcto, actual.cliente);
    assertNull(actual.fechaHasta);
    assertSame(correcto, ficha.cliente);
    assertSame(correcto, pedido.cliente);
    assertSame(correcto, venta.vendedor);
    verify(db, never()).persist(isA(TransferenciaMoto.class));
    verify(db, never()).persist(isA(PropietarioMoto.class));
  }

  @Test
  void omittingTheClientOrSendingTheSameOneKeepsTheOwner() {
    api.updateMotorcycle(moto.id, request(null));
    api.updateMotorcycle(moto.id, request(equivocado.id));

    assertSame(equivocado, actual.cliente);
    verify(db, never()).get(eq(Cliente.class), any());
  }

  @Test
  void theOwnerCannotChangeWhileATransferIsInProgress() {
    moto.estadoOperativo = MotoState.TRANSFERENCIA_EN_PROCESO;

    assertThrows(BusinessException.class, () -> api.updateMotorcycle(moto.id, request(correcto.id)));
    assertSame(equivocado, actual.cliente);
  }

  @Test
  void theBuyerOfAnOpenSaleCannotBecomeItsSeller() {
    VentaFicha venta = new VentaFicha(); venta.vendedor = equivocado; venta.comprador = correcto;
    when(db.all(contains("from VentaFicha"), eq(VentaFicha.class), anyMap())).thenReturn(List.of(venta));

    assertThrows(BusinessException.class, () -> api.updateMotorcycle(moto.id, request(correcto.id)));
    assertSame(equivocado, venta.vendedor);
  }

  private ApiDtos.MotorcycleRequest request(UUID clienteId) { return new ApiDtos.MotorcycleRequest(clienteId, marca.id, "Wave", "A001AAA", null, null, null); }
  private static Cliente cliente(String nombre) { Cliente c = new Cliente(); c.nombre = nombre; c.activo = true; return c; }
}
