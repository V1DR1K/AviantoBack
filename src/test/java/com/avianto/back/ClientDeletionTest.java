package com.avianto.back;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.password.PasswordEncoder;

class ClientDeletionTest {
  private final DataRepository db = mock(DataRepository.class);
  private final ApiService api = new ApiService(db, mock(PasswordEncoder.class), mock(ExchangeRateService.class));
  private final Cliente cliente = new Cliente();

  @BeforeEach
  void setUp() {
    cliente.nombre = "Gaspar duplicado"; cliente.activo = true;
    when(db.get(Cliente.class, cliente.id)).thenReturn(cliente);
  }

  @Test
  void aClientWithoutRecordsIsDeleted() {
    api.deleteClient(cliente.id);

    assertNotNull(cliente.deletedAt);
    assertFalse(cliente.activo);
  }

  @ParameterizedTest
  @ValueSource(strings = {"from PropietarioMoto", "from Ficha f", "from RepuestoPedido", "from VentaFicha", "from TransferenciaMoto"})
  void aClientWithAnyRecordIsKept(String registro) {
    when(db.count(contains(registro), anyMap())).thenReturn(1L);

    BusinessException error = assertThrows(BusinessException.class, () -> api.deleteClient(cliente.id));

    assertTrue(error.getMessage().startsWith("No se puede eliminar"));
    assertNull(cliente.deletedAt);
    assertTrue(cliente.activo);
  }
}
