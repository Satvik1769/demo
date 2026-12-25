package com.tomato.tracking;

import com.tomato.common.Geo;
import java.util.UUID;

/** What travels between instances over Redis pub/sub. */
public record TrackingMessage(UUID orderId, String type, String event, Geo.Point location) {

    static final String CHANNEL = "tomato:track";
    static final String STATUS = "status";
    static final String LOCATION = "location";
}
