package com.tomato.support;

import com.tomato.common.ApiException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderService;
import com.tomato.security.Actor;
import com.tomato.security.Role;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class SupportService {

    public record Answer(String answer, String source, OrderFacts.Facts facts) {
    }

    private final OrderService orderService;
    private final OrderRepository orders;
    private final OrderFacts facts;
    private final AnswerWriter writer;

    public SupportService(OrderService orderService, OrderRepository orders, OrderFacts facts, AnswerWriter writer) {
        this.orderService = orderService;
        this.orders = orders;
        this.facts = facts;
        this.writer = writer;
    }

    /** Without an order id the customer's latest open order is used, else the latest. */
    public Answer ask(Actor actor, String question, UUID orderId) {
        Order order = orderId != null ? orderService.view(actor, orderId) : latest(actor);
        OrderFacts.Facts current = facts.of(order);
        return writer.write(question, current)
                .map(text -> new Answer(text, "llm", current))
                .orElseGet(() -> new Answer(TemplateAnswers.write(current), "rules", current));
    }

    private Order latest(Actor actor) {
        actor.require(Role.CUSTOMER);
        List<Order> recent = orders.recentOfCustomer(actor.id(), 10);
        return recent.stream().filter(o -> !o.status().isTerminal()).findFirst()
                .or(() -> recent.stream().findFirst())
                .orElseThrow(() -> ApiException.notFound("Order"));
    }
}
