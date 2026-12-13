package com.omraty.backend.dto.response;

import java.math.BigDecimal;

/**
 * GET /promo-packages/{packageId}/hotel-options : option d'hôtels proposée dans l'app.
 * startingPrice : prix « à partir de » indicatif saisi par l'admin, null = pas de prix affiché.
 */
public record HotelOptionResponse(
        long id, HotelResponse medinaHotel, HotelResponse meccaHotel, BigDecimal startingPrice) {}
