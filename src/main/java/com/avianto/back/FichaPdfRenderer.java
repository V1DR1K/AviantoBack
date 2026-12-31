package com.avianto.back;

import static com.avianto.back.ApiDtos.FichaResponse;
import static com.avianto.back.ApiDtos.FichaTrabajoResponse;
import static com.avianto.back.ApiDtos.RepuestoItemResponse;
import static com.avianto.back.ApiDtos.RepuestoResponse;

import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.PageSize;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfGState;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import com.lowagie.text.ExceptionConverter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.awt.Color;

/** Builds the branded PDF representation of a workshop ficha. */
final class FichaPdfRenderer {
  private static final Color AVIANTO_BLUE = new Color(48, 52, 139);
  private static final Color AVIANTO_RED = new Color(229, 37, 40);
  private static final Color INK = new Color(30, 34, 55);
  private static final Color MUTED = new Color(91, 99, 130);
  private static final Color SURFACE = new Color(244, 245, 250);
  private static final Color GRID = new Color(215, 219, 235);
  private static final Color WHITE = Color.WHITE;
  private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  private static final Font TITLE = new Font(Font.HELVETICA, 20, Font.BOLD, AVIANTO_BLUE);
  private static final Font SECTION = new Font(Font.HELVETICA, 14, Font.BOLD, AVIANTO_BLUE);
  private static final Font CURRENCY = new Font(Font.HELVETICA, 10, Font.NORMAL, AVIANTO_BLUE);
  private static final float[] WORK_WIDTHS = {3.1f, 1.1f, 1.05f, 1.2f, 1.15f};
  private static final Font BODY = new Font(Font.HELVETICA, 9, Font.NORMAL, INK);
  private static final Font MUTED_FONT = new Font(Font.HELVETICA, 8, Font.NORMAL, MUTED);
  private static final Font FIELD_LABEL = new Font(Font.HELVETICA, 7, Font.NORMAL, MUTED);
  private static final Font FIELD_VALUE = new Font(Font.HELVETICA, 9, Font.BOLD, AVIANTO_BLUE);
  private static final Font TABLE_HEADER = new Font(Font.HELVETICA, 8, Font.BOLD, WHITE);
  private static final Font FOOTER_BRAND = new Font(Font.HELVETICA, 12, Font.BOLD, AVIANTO_BLUE);
  private static final Font PAGE_NUMBER = new Font(Font.HELVETICA, 8, Font.NORMAL, MUTED);

  private static final float SIDE_MARGIN = 42;

  private FichaPdfRenderer() {}

  static byte[] render(FichaResponse ficha, List<RepuestoResponse> repuestos) throws Exception {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    Document document = new Document(PageSize.A4, SIDE_MARGIN, SIDE_MARGIN, 28, 46);
    PdfWriter writer = PdfWriter.getInstance(document, output);
    writer.setPageEvent(new BrandPageEvent(loadAsset("/brand/avianto-isotipo.png")));
    document.open();

    addBrandHeader(document);
    addFichaHeading(document, ficha);
    addFichaDetails(document, ficha);

    if (hasText(ficha.observaciones())) {
      addSectionHeading(document, "Observaciones");
      Paragraph observations = new Paragraph(ficha.observaciones().trim(), BODY);
      observations.setLeading(13);
      observations.setSpacingAfter(3);
      document.add(observations);
    }

    boolean hayDolares = ficha.trabajos().stream().anyMatch(t -> isUsd(t) && !"Cancelado".equals(t.estadoTrabajo()));
    List<FichaTrabajoResponse> enPesos = hayDolares ? ficha.trabajos().stream().filter(t -> !isUsd(t)).toList() : ficha.trabajos();
    addSectionHeading(document, "Trabajos y servicios");
    if (hayDolares) addCurrencyHeading(document, "En pesos");
    addWorkTable(document, enPesos, false);

    BigDecimal subtotalTrabajos = subtotal(enPesos, false);
    if (!hayDolares) {
      BigDecimal despuesDescuento = subtotalTrabajos.subtract(ficha.descuentoGlobal()).max(BigDecimal.ZERO);
      BigDecimal iva = ficha.iva() ? ficha.total().subtract(despuesDescuento).max(BigDecimal.ZERO) : BigDecimal.ZERO;
      PdfPTable workTotals = createTotalsTable();
      addTotalRow(workTotals, "Subtotal trabajos (descuentos unitarios aplicados)", currency(subtotalTrabajos), false);
      if (ficha.descuentoGlobal().signum() > 0) {
        addTotalRow(workTotals, "Descuento global", "- " + currency(ficha.descuentoGlobal()), false);
      }
      if (ficha.descuentoGlobal().signum() > 0 || ficha.iva()) {
        addTotalRow(workTotals, "Base imponible trabajos", currency(despuesDescuento), false);
      }
      if (ficha.iva()) addTotalRow(workTotals, "IVA 21%", currency(iva), false);
      addTotalRow(workTotals, "Total ficha", currency(ficha.total()), true);
      document.add(workTotals);
    } else {
      addAccountTotals(document, ficha, subtotalTrabajos, false);
      List<FichaTrabajoResponse> enDolares = ficha.trabajos().stream().filter(FichaPdfRenderer::isUsd).toList();
      addCurrencyHeading(document, "En dólares");
      addWorkTable(document, enDolares, true);
      addAccountTotals(document, ficha, subtotal(enDolares, true), true);
    }

    addSectionHeading(document, "Pedidos de repuestos y accesorios vinculados");
    BigDecimal totalRepuestos = BigDecimal.ZERO;
    BigDecimal totalRepuestosUsd = BigDecimal.ZERO;
    if (repuestos.isEmpty()) {
      document.add(new Paragraph("No hay pedidos vinculados a esta ficha.", MUTED_FONT));
    }
    for (RepuestoResponse pedido : repuestos) {
      Paragraph orderHeading = new Paragraph(
          display(pedido.numero()) + "  ·  " + display(pedido.estado()) + "  ·  Proveedor: " + display(pedido.proveedor()),
          new Font(Font.HELVETICA, 9, Font.BOLD, AVIANTO_BLUE));
      orderHeading.setSpacingBefore(7);
      orderHeading.setSpacingAfter(4);
      document.add(orderHeading);
      if (hasText(pedido.observaciones())) {
        Paragraph note = new Paragraph("Observación del pedido: " + pedido.observaciones().trim(), MUTED_FONT);
        note.setSpacingAfter(4);
        document.add(note);
      }

      PdfPTable items = createTable(new float[] {2.7f, 1f, .7f, 1.2f, 1f, 1.1f},
          "Ítem", "Tipo", "Cant.", "Estado", "Precio", "Subtotal");
      int itemRow = 0;
      for (RepuestoItemResponse item : pedido.items()) {
        Color rowSurface = itemRow++ % 2 == 0 ? WHITE : SURFACE;
        addBodyCell(items, display(item.descripcion()), rowSurface);
        addBodyCell(items, item.tipo().label(), rowSurface);
        addBodyCell(items, quantity(item.cantidad()), rowSurface);
        addBodyCell(items, display(item.estado()), rowSurface);
        boolean usd = "USD".equals(item.moneda());
        addBodyCell(items, usd ? foreignCurrency(item.precioVenta()) : currency(item.precioVenta()), rowSurface);
        addBodyCell(items, usd ? foreignCurrency(item.subtotalVenta()) : currency(item.subtotalVenta()), rowSurface);
        if (hasText(item.observaciones())) {
          addSpanCell(items, "Observación: " + item.observaciones().trim(), MUTED_FONT, 6);
        }
      }
      document.add(items);
      if (!"Cancelado".equals(pedido.estado())) {
        totalRepuestos = totalRepuestos.add(pedido.totalVenta());
        totalRepuestosUsd = totalRepuestosUsd.add(orZero(pedido.totalVentaUsd()));
      }
    }

    PdfPTable finalTotal = createPairedTotalsTable();
    CurrencyTotals porMoneda = currencyTotals(ficha, totalRepuestos, totalRepuestosUsd);
    if (porMoneda != null) {
      finalTotal = createTotalsTable();
      if (ficha.cobroEnPesos()) {
        // Ficha anterior a los dos saldos: el importe que se cobra es uno solo, en pesos.
        addTotalRow(finalTotal, "Total a pagar en pesos (incluye los trabajos en dólares)", currency(ficha.total().add(totalRepuestos)), true);
        if (totalRepuestosUsd.signum() > 0) addTotalRow(finalTotal, "Repuestos en dólares (aparte)", foreignCurrency(totalRepuestosUsd), true);
      } else {
        addTotalRow(finalTotal, "Total a pagar en pesos", currency(porMoneda.pesos()), true);
        addTotalRow(finalTotal, "Total a pagar en dólares (aparte)", foreignCurrency(porMoneda.dolares()), true);
      }
    } else {
      addPairedTotalRow(finalTotal, "Total repuestos vinculados", currency(totalRepuestos),
          "TOTAL PRESUPUESTO", currency(ficha.total().add(totalRepuestos)));
    }
    finalTotal.setSpacingBefore(8);
    if (porMoneda == null) document.add(finalTotal);
    else addTotalsSection(document, finalTotal, !ficha.cobroEnPesos());

    document.close();
    return output.toByteArray();
  }

  private static boolean isUsd(FichaTrabajoResponse trabajo) {
    return "USD".equals(trabajo.monedaOrigen());
  }

  /** Neto de un renglón en la moneda en la que se anotó. */
  private static BigDecimal net(FichaTrabajoResponse trabajo, boolean usd) {
    return usd ? orZero(trabajo.precioOrigen()).subtract(orZero(trabajo.descuentoOrigen())) : trabajo.subtotal();
  }

  private static BigDecimal subtotal(List<FichaTrabajoResponse> trabajos, boolean usd) {
    return trabajos.stream()
        .filter(trabajo -> !"Cancelado".equals(trabajo.estadoTrabajo()))
        .map(trabajo -> net(trabajo, usd))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private static void addCurrencyHeading(Document document, String title) throws Exception {
    Paragraph heading = new Paragraph(title, CURRENCY);
    heading.setSpacingBefore(6);
    heading.setSpacingAfter(4);
    document.add(heading);
  }

  private static void addWorkTable(Document document, List<FichaTrabajoResponse> lines, boolean usd) throws Exception {
    if (lines.isEmpty()) {
      document.add(new Paragraph("No hay trabajos en esta moneda.", MUTED_FONT));
      return;
    }
    PdfPTable trabajos = createTable(WORK_WIDTHS,
        "Descripción", "Estado", "Precio", "Desc. unit.", "Subtotal");
    int workRow = 0;
    for (FichaTrabajoResponse trabajo : lines) {
      Color rowSurface = workRow++ % 2 == 0 ? WHITE : SURFACE;
      addBodyCell(trabajos, display(trabajo.descripcion()), rowSurface);
      addBodyCell(trabajos, display(trabajo.estadoTrabajo()), rowSurface);
      addBodyCell(trabajos, usd ? foreignCurrency(trabajo.precioOrigen()) : currency(trabajo.precioUnitario()), rowSurface);
      addBodyCell(trabajos, unitDiscount(trabajo), rowSurface);
      addBodyCell(trabajos, "Cancelado".equals(trabajo.estadoTrabajo()) ? "—"
          : usd ? foreignCurrency(net(trabajo, true)) : currency(trabajo.subtotal()), rowSurface);
      if (hasText(trabajo.observacionTrabajo())) {
        addSpanCell(trabajos, "Observación: " + trabajo.observacionTrabajo().trim(), MUTED_FONT, 5);
      }
    }
    document.add(trabajos);
  }

  /** Subtotal, descuento global proporcional e IVA de una de las dos monedas. */
  private static void addAccountTotals(Document document, FichaResponse ficha, BigDecimal subtotal, boolean usd) throws Exception {
    BigDecimal base = subtotal.multiply(discountRatio(ficha)).setScale(2, RoundingMode.HALF_UP);
    // El total de cada moneda es el mismo sobre el que se cobra; el IVA es la diferencia con la base.
    BigDecimal stored = usd ? ficha.totalUsd() : ficha.total();
    BigDecimal iva = !ficha.iva() ? BigDecimal.ZERO
        : ficha.cobroEnPesos() ? base.multiply(new BigDecimal("0.21")).setScale(2, RoundingMode.HALF_UP) : stored.subtract(base).max(BigDecimal.ZERO);
    PdfPTable totals = createTotalsTable();
    addTotalRow(totals, "Subtotal trabajos (descuentos unitarios aplicados)", usd ? foreignCurrency(subtotal) : currency(subtotal), false);
    if (subtotal.compareTo(base) > 0) {
      BigDecimal discount = subtotal.subtract(base);
      addTotalRow(totals, "Descuento global", "- " + (usd ? foreignCurrency(discount) : currency(discount)), false);
    }
    if (ficha.iva()) addTotalRow(totals, "IVA 21%", usd ? foreignCurrency(iva) : currency(iva), false);
    BigDecimal total = base.add(iva);
    addTotalRow(totals, usd ? "Total trabajos en dólares" : "Total trabajos en pesos", usd ? foreignCurrency(total) : currency(total), true);
    document.add(totals);
  }

  /** Parte del subtotal que queda después del descuento global (cargado en pesos). */
  private static BigDecimal discountRatio(FichaResponse ficha) {
    BigDecimal converted = subtotal(ficha.trabajos(), false);
    return converted.signum() > 0
        ? converted.subtract(orZero(ficha.descuentoGlobal())).max(BigDecimal.ZERO).divide(converted, MathContext.DECIMAL64)
        : BigDecimal.ONE;
  }

  record CurrencyTotals(BigDecimal pesos, BigDecimal dolares) {}

  /**
   * Totales según la moneda en la que se anotó cada trabajo; null si no hay trabajos activos en
   * dólares. El descuento global (en pesos) se reparte en proporción y el IVA se aplica a cada
   * moneda; cada repuesto suma en la moneda en la que se anotó.
   */
  static CurrencyTotals currencyTotals(FichaResponse ficha, BigDecimal totalRepuestos, BigDecimal totalRepuestosUsd) {
    List<FichaTrabajoResponse> activos = ficha.trabajos().stream()
        .filter(trabajo -> !"Cancelado".equals(trabajo.estadoTrabajo()))
        .toList();
    if (totalRepuestosUsd.signum() == 0 && activos.stream().noneMatch(trabajo -> "USD".equals(trabajo.monedaOrigen()))) return null;
    if (!ficha.cobroEnPesos()) return new CurrencyTotals(
        ficha.total().add(totalRepuestos).setScale(2, RoundingMode.HALF_UP), orZero(ficha.totalUsd()).add(totalRepuestosUsd).setScale(2, RoundingMode.HALF_UP));

    BigDecimal pesos = BigDecimal.ZERO;
    BigDecimal dolares = BigDecimal.ZERO;
    for (FichaTrabajoResponse trabajo : activos) {
      if ("USD".equals(trabajo.monedaOrigen())) {
        dolares = dolares.add(orZero(trabajo.precioOrigen()).subtract(orZero(trabajo.descuentoOrigen())));
      } else {
        pesos = pesos.add(trabajo.subtotal());
      }
    }
    BigDecimal proporcion = discountRatio(ficha);
    BigDecimal factor = ficha.iva() ? proporcion.multiply(new BigDecimal("1.21")) : proporcion;
    return new CurrencyTotals(
        pesos.multiply(factor).add(totalRepuestos).setScale(2, RoundingMode.HALF_UP),
        dolares.multiply(factor).add(totalRepuestosUsd).setScale(2, RoundingMode.HALF_UP));
  }

  private static BigDecimal orZero(BigDecimal amount) {
    return amount == null ? BigDecimal.ZERO : amount;
  }

  private static void addBrandHeader(Document document) throws Exception {
    Image lockup = Image.getInstance(loadAsset("/brand/avianto-lockup.png"));
    lockup.scaleToFit(200, 42);
    lockup.setAlignment(Image.ALIGN_CENTER);
    lockup.setSpacingAfter(3);
    document.add(lockup);

    Paragraph descriptor = new Paragraph("Mecánica integral de motos", MUTED_FONT);
    descriptor.setAlignment(Element.ALIGN_CENTER);
    descriptor.setSpacingAfter(6);
    document.add(descriptor);

    PdfPTable brandRule = new PdfPTable(new float[] {8, 1});
    brandRule.setWidthPercentage(100);
    brandRule.setSpacingAfter(8);
    addRuleCell(brandRule, AVIANTO_BLUE);
    addRuleCell(brandRule, AVIANTO_RED);
    document.add(brandRule);
  }

  private static void addFichaHeading(Document document, FichaResponse ficha) throws DocumentException {
    Paragraph title = new Paragraph("Ficha " + display(ficha.numero()), TITLE);
    title.setSpacingAfter(3);
    document.add(title);

    Paragraph subtitle = new Paragraph("Resumen de trabajo y presupuesto", BODY);
    subtitle.setSpacingAfter(7);
    document.add(subtitle);

    PdfPTable status = new PdfPTable(new float[] {1, 1});
    status.setWidthPercentage(100);
    status.setSpacingAfter(7);
    addStatusCell(status, "ESTADO", display(ficha.estado()), AVIANTO_BLUE);
    addStatusCell(status, "PAGO", display(ficha.estadoPago()), AVIANTO_RED);
    document.add(status);
  }

  private static void addFichaDetails(Document document, FichaResponse ficha) throws DocumentException {
    PdfPTable details = new PdfPTable(3);
    details.setWidthPercentage(100);
    details.setSpacingBefore(3);
    details.setSpacingAfter(4);
    details.setKeepTogether(true);
    addFieldCell(details, "Cliente", ficha.cliente());
    addFieldCell(details, "Moto", ficha.moto());
    addFieldCell(details, "Dominio", ficha.patente());
    addFieldCell(details, "Ingreso", date(ficha.fechaIngreso()));
    addFieldCell(details, "Entrega estimada", date(ficha.fechaEntregaEstimada()));
    addFieldCell(details, "Kilometraje de ingreso", ficha.kilometrajeIngreso() == null ? "—" : ficha.kilometrajeIngreso() + " km");
    document.add(details);
  }

  /** El título y sus totales pasan juntos a la hoja siguiente: un saldo nunca queda solo. */
  private static void addTotalsSection(Document document, PdfPTable totals, boolean separateAccounts) throws DocumentException {
    PdfPCell cell = new PdfPCell();
    cell.setBorder(Rectangle.NO_BORDER);
    cell.setPadding(0);
    Paragraph heading = new Paragraph("Totales de la ficha", SECTION);
    heading.setSpacingAfter(5);
    cell.addElement(heading);
    if (separateAccounts) cell.addElement(new Paragraph("Son dos cuentas separadas: se pagan las dos, cada una en su moneda.", MUTED_FONT));
    totals.setWidthPercentage(100);
    cell.addElement(totals);
    PdfPTable section = new PdfPTable(1);
    section.setWidthPercentage(100);
    section.setSpacingBefore(7);
    section.setKeepTogether(true);
    section.addCell(cell);
    document.add(section);
  }

  private static void addSectionHeading(Document document, String title) throws DocumentException {
    Paragraph heading = new Paragraph(title, SECTION);
    heading.setSpacingBefore(7);
    heading.setSpacingAfter(5);
    document.add(heading);
  }

  private static PdfPTable createTable(float[] widths, String... headers) throws DocumentException {
    PdfPTable table = new PdfPTable(widths);
    table.setWidthPercentage(100);
    table.setHeaderRows(1);
    table.setSplitRows(true);
    table.setSpacingAfter(5);
    for (String header : headers) {
      PdfPCell cell = new PdfPCell(new Phrase(header, TABLE_HEADER));
      cell.setBackgroundColor(AVIANTO_BLUE);
      cell.setHorizontalAlignment(Element.ALIGN_LEFT);
      cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
      cell.setPadding(6);
      cell.setBorderColor(AVIANTO_BLUE);
      table.addCell(cell);
    }
    return table;
  }

  private static PdfPTable createTotalsTable() throws DocumentException {
    // Mismas columnas que la tabla de trabajos, para que los importes queden alineados con «Subtotal».
    PdfPTable table = new PdfPTable(WORK_WIDTHS);
    table.setWidthPercentage(100);
    table.setHorizontalAlignment(Element.ALIGN_LEFT);
    table.setSpacingBefore(3);
    table.setSpacingAfter(4);
    return table;
  }

  private static PdfPTable createPairedTotalsTable() throws DocumentException {
    PdfPTable table = new PdfPTable(new float[] {2.1f, 1.3f, 2.1f, 1.3f});
    table.setWidthPercentage(100);
    table.setHorizontalAlignment(Element.ALIGN_LEFT);
    table.setSpacingBefore(3);
    table.setSpacingAfter(4);
    table.setKeepTogether(true);
    return table;
  }

  private static void addTotalRow(PdfPTable table, String label, String value, boolean emphasized) {
    Color background = emphasized ? AVIANTO_BLUE : SURFACE;
    Font font = emphasized ? new Font(Font.HELVETICA, 9, Font.BOLD, WHITE) : BODY;
    PdfPCell labelCell = new PdfPCell(new Phrase(label, font));
    PdfPCell valueCell = new PdfPCell(new Phrase(value, font));
    for (PdfPCell cell : List.of(labelCell, valueCell)) {
      cell.setBackgroundColor(background);
      cell.setBorderColor(emphasized ? AVIANTO_BLUE : GRID);
      cell.setPadding(7);
    }
    labelCell.setColspan(3);
    // El importe ocupa «Desc. unit.» y «Subtotal», y arranca donde arranca la columna «Subtotal».
    valueCell.setColspan(2);
    valueCell.setPaddingLeft(columnWidth(3) + 5);
    valueCell.setPaddingRight(2);
    valueCell.setNoWrap(true);
    table.addCell(labelCell);
    table.addCell(valueCell);
  }

  /** Ancho en puntos de una columna de la tabla de trabajos, que ocupa todo el ancho útil. */
  private static float columnWidth(int column) {
    float total = 0;
    for (float width : WORK_WIDTHS) total += width;
    return (PageSize.A4.getWidth() - 2 * SIDE_MARGIN) * WORK_WIDTHS[column] / total;
  }

  private static void addPairedTotalRow(
      PdfPTable table, String leftLabel, String leftValue, String rightLabel, String rightValue) {
    addPairedTotalCell(table, leftLabel, SURFACE, BODY, GRID, false);
    addPairedTotalCell(table, leftValue, SURFACE, BODY, GRID, true);
    Font emphasized = new Font(Font.HELVETICA, 9, Font.BOLD, WHITE);
    addPairedTotalCell(table, rightLabel, AVIANTO_BLUE, emphasized, AVIANTO_BLUE, false);
    addPairedTotalCell(table, rightValue, AVIANTO_BLUE, emphasized, AVIANTO_BLUE, true);
  }

  private static void addPairedTotalCell(
      PdfPTable table, String value, Color background, Font font, Color border, boolean alignRight) {
    PdfPCell cell = new PdfPCell(new Phrase(value, font));
    cell.setBackgroundColor(background);
    cell.setBorderColor(border);
    cell.setPadding(7);
    cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
    if (alignRight) {
      cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
      cell.setNoWrap(true);
    }
    table.addCell(cell);
  }

  private static void addBodyCell(PdfPTable table, String value, Color background) {
    PdfPCell cell = new PdfPCell(new Phrase(value, BODY));
    cell.setBackgroundColor(background);
    cell.setBorderColor(GRID);
    cell.setPadding(5);
    cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
    table.addCell(cell);
  }

  private static void addSpanCell(PdfPTable table, String value, Font font, int columns) {
    PdfPCell cell = new PdfPCell(new Phrase(value, font));
    cell.setColspan(columns);
    cell.setBackgroundColor(SURFACE);
    cell.setBorderColor(GRID);
    cell.setPadding(5);
    table.addCell(cell);
  }

  private static void addFieldCell(PdfPTable table, String label, String value) {
    Phrase phrase = new Phrase();
    phrase.add(new Chunk(label.toUpperCase(Locale.ROOT) + "\n", FIELD_LABEL));
    phrase.add(new Chunk(display(value), FIELD_VALUE));
    PdfPCell cell = new PdfPCell(phrase);
    cell.setBackgroundColor(SURFACE);
    cell.setBorderColor(GRID);
    cell.setLeading(12, 0); // Separa la etiqueta del valor para que no se encimen.
    cell.setPadding(8);
    cell.setMinimumHeight(38);
    table.addCell(cell);
  }

  private static void addStatusCell(PdfPTable table, String label, String value, Color accent) {
    Phrase phrase = new Phrase();
    phrase.add(new Chunk(label + "\n", FIELD_LABEL));
    phrase.add(new Chunk(value, new Font(Font.HELVETICA, 9, Font.BOLD, accent)));
    PdfPCell cell = new PdfPCell(phrase);
    cell.setBackgroundColor(SURFACE);
    cell.setBorderColor(GRID);
    cell.setLeading(12, 0); // Separa la etiqueta del valor para que no se encimen.
    cell.setPadding(7);
    table.addCell(cell);
  }

  private static void addRuleCell(PdfPTable table, Color color) {
    PdfPCell cell = new PdfPCell(new Phrase(" "));
    cell.setBackgroundColor(color);
    cell.setBorder(Rectangle.NO_BORDER);
    cell.setFixedHeight(3);
    table.addCell(cell);
  }

  private static String currency(BigDecimal amount) {
    BigDecimal value = amount == null ? BigDecimal.ZERO : amount;
    DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("es-AR"));
    DecimalFormat format = new DecimalFormat("#,##0.00", symbols);
    format.setRoundingMode(RoundingMode.HALF_UP);
    return "$ " + format.format(value);
  }

  private static String unitDiscount(FichaTrabajoResponse trabajo) {
    BigDecimal discount = trabajo.descuento() == null ? BigDecimal.ZERO : trabajo.descuento();
    if (discount.signum() <= 0) return "—";
    BigDecimal percentage = trabajo.descuentoPorcentaje();
    if (percentage == null || percentage.signum() == 0) {
      BigDecimal originalPrice = "USD".equals(trabajo.monedaOrigen()) && trabajo.precioOrigen() != null
          ? trabajo.precioOrigen() : trabajo.precioUnitario();
      BigDecimal originalDiscount = "USD".equals(trabajo.monedaOrigen()) && trabajo.descuentoOrigen() != null
          ? trabajo.descuentoOrigen() : discount;
      percentage = originalPrice == null || originalPrice.signum() <= 0
          ? BigDecimal.ZERO
          : originalDiscount.multiply(new BigDecimal("100")).divide(originalPrice, 2, RoundingMode.HALF_UP);
    }
    DecimalFormat percentageFormat = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.forLanguageTag("es-AR")));
    percentageFormat.setRoundingMode(RoundingMode.HALF_UP);
    return percentageFormat.format(percentage) + "%\n" + currency(discount);
  }

  private static String foreignCurrency(BigDecimal amount) {
    DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("es-AR"));
    DecimalFormat format = new DecimalFormat("#,##0.00", symbols);
    format.setRoundingMode(RoundingMode.HALF_UP);
    return "USD " + format.format(amount == null ? BigDecimal.ZERO : amount);
  }

  private static String quoteDate(Instant value) {
    return DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
        .withZone(ZoneId.of("America/Argentina/Buenos_Aires")).format(value);
  }

  private static String quantity(BigDecimal amount) {
    return amount == null ? "0" : amount.stripTrailingZeros().toPlainString();
  }

  private static String date(LocalDate value) {
    return value == null ? "—" : value.format(DATE_FORMAT);
  }

  private static String display(String value) {
    return value == null || value.isBlank() ? "—" : value.trim();
  }

  private static boolean hasText(String value) {
    return value != null && !value.isBlank();
  }

  private static byte[] loadAsset(String path) throws IOException {
    try (InputStream stream = FichaPdfRenderer.class.getResourceAsStream(path)) {
      if (stream == null) throw new IOException("Missing PDF brand asset: " + path);
      return stream.readAllBytes();
    }
  }

  private static final class BrandPageEvent extends PdfPageEventHelper {
    private final byte[] watermarkBytes;

    private BrandPageEvent(byte[] watermarkBytes) {
      this.watermarkBytes = watermarkBytes;
    }

    @Override
    public void onEndPage(PdfWriter writer, Document document) {
      PdfContentByte canvas = writer.getDirectContent();
      addWatermark(canvas, writer, document);
      canvas.saveState();
      canvas.setLineWidth(.7f);
      canvas.setColorStroke(GRID);
      canvas.moveTo(document.left(), 31);
      canvas.lineTo(document.right(), 31);
      canvas.stroke();
      canvas.setColorStroke(AVIANTO_RED);
      canvas.setLineWidth(2f);
      canvas.moveTo(document.left(), 31);
      canvas.lineTo(document.left() + 32, 31);
      canvas.stroke();
      ColumnText.showTextAligned(canvas, Element.ALIGN_CENTER,
          new Phrase("AVIANTO · Mecánica integral de motos", FOOTER_BRAND),
          (document.left() + document.right()) / 2, 15, 0);
      ColumnText.showTextAligned(canvas, Element.ALIGN_RIGHT,
          new Phrase("Página " + writer.getPageNumber(), PAGE_NUMBER), document.right(), 18, 0);
      canvas.restoreState();
    }

    /** Va por encima del contenido, muy transparente: debajo la tapaban los fondos de las tablas. */
    private void addWatermark(PdfContentByte canvas, PdfWriter writer, Document document) {
      try {
        Image watermark = Image.getInstance(watermarkBytes);
        watermark.scaleToFit(document.right() - document.left(), 400);
        watermark.setAbsolutePosition(
            (writer.getPageSize().getWidth() - watermark.getScaledWidth()) / 2,
            (writer.getPageSize().getHeight() - watermark.getScaledHeight()) / 2);
        PdfGState state = new PdfGState();
        state.setFillOpacity(0.06f);
        state.setStrokeOpacity(0.06f);
        canvas.saveState();
        canvas.setGState(state);
        canvas.addImage(watermark);
        canvas.restoreState();
      } catch (Exception exception) {
        throw new ExceptionConverter(exception);
      }
    }
  }
}
