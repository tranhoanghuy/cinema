package com.cinetix.booking.domain.port.outbound;

import com.cinetix.common.domain.valueobject.Money;

import java.util.Map;
import java.util.UUID;

/** Authoritative combo prices (cinema-service). Client-sent combo prices are never trusted. */
public interface ComboCatalogPort {

    /** Prices of all currently active combos, keyed by combo id. Throws if the catalog is unreachable. */
    Map<UUID, Money> activeComboPrices();
}
