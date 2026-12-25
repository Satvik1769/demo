package com.tomato.location;

import com.tomato.common.Settings;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OfflineSweeper {

    private static final Logger log = LoggerFactory.getLogger(OfflineSweeper.class);

    private final RiderLocations locations;
    private final Settings settings;

    public OfflineSweeper(RiderLocations locations, Settings settings) {
        this.locations = locations;
        this.settings = settings;
    }

    @Scheduled(fixedDelayString = "PT5S")
    void sweep() {
        int evicted = locations.evictSilent(Duration.ofSeconds(settings.number("location.offline_after_seconds")));
        if (evicted > 0) {
            log.info("{} riders went offline", evicted);
        }
    }
}
