package br.com.casadasmolduras.model;

import java.util.List;

public record QuotePage(List<QuoteDetail> items, int page, int pageSize, boolean hasNext) {}
