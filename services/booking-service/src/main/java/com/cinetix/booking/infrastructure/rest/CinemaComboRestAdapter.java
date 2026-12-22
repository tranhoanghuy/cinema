package com.cinetix.booking.infrastructure.rest;

import com.cinetix.booking.domain.port.outbound.ComboCatalogPort;
import com.cinetix.common.domain.valueobject.Money;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class CinemaComboRestAdapter implements ComboCatalogPort {

    private final RestClient restClient;

    public CinemaComboRestAdapter(RestClient.Builder builder,
                                  @Value("${cinetix.cinema-service.base-url:http://localhost:8085}") String baseUrl) {
        this.restClient = builder.baseUrl(baseUrl).build();
    }

    @Override
    public Map<UUID, Money> activeComboPrices() {
        // Envelope: ApiResponse { success, data: [ { id, price, active, ... } ] }.
        // Non-2xx raises RestClientException, so the booking fails closed.
        JsonNode body = restClient.get().uri("/api/v1/cinemas/combos").retrieve().body(JsonNode.class);
        if (body == null || !body.path("data").isArray())
            throw new IllegalStateException("Unexpected combo catalog response");
        Map<UUID, Money> prices = new HashMap<>();
        for (JsonNode combo : body.path("data")) {
            if (!combo.path("active").asBoolean(true)) continue;
            prices.put(UUID.fromString(combo.path("id").asText()), Money.ofVnd(combo.path("price").asLong()));
        }
        return prices;
    }
}
