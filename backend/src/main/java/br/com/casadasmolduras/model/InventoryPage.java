package br.com.casadasmolduras.model;

import java.util.List;

public record InventoryPage(List<InventoryItem> items, int page, int pageSize, boolean hasNext) {}
