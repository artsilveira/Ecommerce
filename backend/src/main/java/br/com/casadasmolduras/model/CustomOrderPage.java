package br.com.casadasmolduras.model;

import java.util.List;

public record CustomOrderPage(List<CustomOrder> items, int page, int pageSize, boolean hasNext) {}
