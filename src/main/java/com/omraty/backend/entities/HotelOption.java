package com.omraty.backend.entities;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Option d'hôtels d'un départ de l'offre (voir migration V73, HotelOptionService) : un hôtel à
 * Médine et un à La Mecque. startingPrice : prix « à partir de » indicatif saisi par l'admin (null
 * = pas de prix affiché), sans effet sur le montant payé.
 */
public record HotelOption(
        long id,
        long packageId,
        long medinaHotelId,
        long meccaHotelId,
        BigDecimal startingPrice,
        boolean enabled,
        int displayOrder,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {}
