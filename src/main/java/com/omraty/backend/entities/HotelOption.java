package com.omraty.backend.entities;

import java.time.LocalDateTime;

/**
 * Option d'hôtels d'un départ de l'offre (voir migrations V73, V74, HotelOptionService) : un hôtel
 * à Médine et un à La Mecque. Ses prix de chambres sont dans hotel_option_formula_price.
 */
public record HotelOption(
        long id,
        long packageId,
        long medinaHotelId,
        long meccaHotelId,
        boolean enabled,
        int displayOrder,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {}
