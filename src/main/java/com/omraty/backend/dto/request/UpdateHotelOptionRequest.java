package com.omraty.backend.dto.request;

import java.math.BigDecimal;

/** PATCH /admin/hotel-options/{id} : seuls les champs fournis (non null) sont modifiés. */
public record UpdateHotelOptionRequest(
        Long packageId,
        Long medinaHotelId,
        Long meccaHotelId,
        BigDecimal startingPrice,
        Boolean enabled,
        Integer displayOrder) {}
