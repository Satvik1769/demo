package com.tomato.dispatch;

import com.tomato.security.Actor;
import com.tomato.security.Role;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/riders/{id}/offers")
public class OfferController {

    private final DispatchRepository repository;
    private final OfferService offers;

    public OfferController(DispatchRepository repository, OfferService offers) {
        this.repository = repository;
        this.offers = offers;
    }

    @GetMapping
    Map<String, List<DispatchRepository.OfferSummary>> list(@AuthenticationPrincipal Actor actor,
                                                            @PathVariable UUID id) {
        actor.requireSelf(Role.RIDER, id);
        return Map.of("offers", repository.openOffers(id));
    }

    @PostMapping("/{offerId}/accept")
    OfferService.Accepted accept(@AuthenticationPrincipal Actor actor, @PathVariable UUID id,
                                 @PathVariable UUID offerId) {
        actor.requireSelf(Role.RIDER, id);
        return offers.accept(id, offerId);
    }
}
