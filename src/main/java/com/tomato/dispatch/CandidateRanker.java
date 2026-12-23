package com.tomato.dispatch;

import com.tomato.common.Geo;
import com.tomato.common.Settings;
import com.tomato.location.RiderLocations;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Nearest first. A rider already carrying an order competes on distance only when the new order fits the same
 * trip (batching); otherwise every idle rider is preferred.
 */
@Component
public class CandidateRanker {

    private record Ranked(UUID riderId, int tier, double metres) {
    }

    private final RiderLocations locations;
    private final DispatchRepository repository;
    private final OrderRepository orders;
    private final Settings settings;

    public CandidateRanker(RiderLocations locations, DispatchRepository repository, OrderRepository orders,
                           Settings settings) {
        this.locations = locations;
        this.repository = repository;
        this.orders = orders;
        this.settings = settings;
    }

    public List<UUID> rank(Order order, Set<UUID> excluded) {
        double radius = settings.number("dispatch.radius_m");
        if (repository.queueDepth() > settings.number("dispatch.surge_waiting_orders")) {
            radius *= settings.decimal("dispatch.surge_radius_multiplier");
        }
        List<RiderLocations.Nearby> nearby =
                locations.nearest(order.pickup(), radius, settings.number("dispatch.candidate_limit"));
        Map<UUID, DispatchRepository.Load> loads =
                repository.loads(nearby.stream().map(RiderLocations.Nearby::riderId).toList());
        return nearby.stream()
                .filter(n -> !excluded.contains(n.riderId()))
                .filter(n -> loads.containsKey(n.riderId()) && loads.get(n.riderId()).hasRoom())
                .map(n -> new Ranked(n.riderId(), tier(order, n.riderId(), loads.get(n.riderId())), n.metres()))
                .sorted(Comparator.comparingInt(Ranked::tier).thenComparingDouble(Ranked::metres))
                .map(Ranked::riderId)
                .toList();
    }

    private int tier(Order order, UUID riderId, DispatchRepository.Load load) {
        if (load.active() + load.pending() == 0) {
            return 0;
        }
        double reach = settings.number("dispatch.batch_radius_m");
        List<Order> carried = orders.activeOfRider(riderId);
        boolean sameTrip = !carried.isEmpty() && carried.stream().allMatch(c ->
                c.pickedUpAt() == null
                        && Geo.metres(c.pickup(), order.pickup()) <= reach
                        && Geo.metres(c.drop(), order.drop()) <= reach);
        return sameTrip ? 0 : 1;
    }
}
