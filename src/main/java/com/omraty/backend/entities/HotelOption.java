package com.omraty.backend.entities;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Option d'hôtels d'un départ de l'offre (voir migration V73, HotelOptionService) : un hôtel à
 * Médine et un à La Mecque, avec un supplément par personne ajouté au prix des cartes de l'offre.
 */
public record HotelOption(
        long id,
        long packageId,
        long medinaHotelId,
        long meccaHotelId,
        BigDecimal supplement,
        boolean enabled,
        int displayOrder,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {}
