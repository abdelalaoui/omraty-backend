package com.omraty.backend.dto.request;

import java.math.BigDecimal;
import java.util.Map;

/**
 * PATCH /admin/hotel-options/{id} : seuls les champs fournis (non null) sont modifiés. prices : id
 * de carte -> prix ; une valeur null retire le prix de cette chambre pour l'option.
 */
public record UpdateHotelOptionRequest(
        Long packageId,
        Long medinaHotelId,
        Long meccaHotelId,
        Boolean enabled,
        Integer displayOrder,
        Map<Long, BigDecimal> prices) {}
