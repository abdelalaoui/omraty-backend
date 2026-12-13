package com.omraty.backend.dto.response;

import java.math.BigDecimal;

/**
 * GET /promo-packages/{packageId}/hotel-options : option d'hôtels proposée dans l'app.
 * startingPrice : prix « à partir de » par personne, calculé depuis les prix des chambres de
 * l'option (null si aucune chambre n'a de prix).
 */
public record HotelOptionResponse(
        long id, HotelResponse medinaHotel, HotelResponse meccaHotel, BigDecimal startingPrice) {}
