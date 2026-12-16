package br.com.casadasmolduras.model;

import java.util.List;

public record SupportRequestPage(List<SupportRequest> items, int page, int pageSize, boolean hasNext) {
    public SupportRequestPage {
        items = List.copyOf(items);
    }
}
