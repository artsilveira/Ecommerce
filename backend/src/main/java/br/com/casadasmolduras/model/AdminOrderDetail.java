package br.com.casadasmolduras.model;

import java.util.List;

public record AdminOrderDetail(OrderDetail order, Customer customer, List<History> history, List<String> allowedTransitions) {
    public record Customer(long id, String name, String email) { }
    public record History(long id, Long performedBy, String actorName, String previousStatus, String newStatus, String reason, String createdAt) { }
    public AdminOrderDetail { history = List.copyOf(history); allowedTransitions = List.copyOf(allowedTransitions); }
}
