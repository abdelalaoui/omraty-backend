package com.omraty.backend.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** GET/POST/PATCH /admin/hotel-options. */
public record AdminHotelOptionResponse(
        long id,
        long packageId,
        long medinaHotelId,
        long meccaHotelId,
        BigDecimal startingPrice,
        boolean enabled,
        int displayOrder,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {}
