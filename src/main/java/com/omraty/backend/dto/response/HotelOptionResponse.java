package com.omraty.backend.dto.response;

import java.math.BigDecimal;

/**
 * GET /promo-packages/{packageId}/hotel-options : option d'hôtels proposée dans l'app. supplement :
 * ajouté par personne au prix des cartes de l'offre. startingPrice : prix « à partir de » par
 * personne (carte la moins chère du départ + supplément), null si aucune carte n'a de prix.
 */
public record HotelOptionResponse(
        long id,
        HotelResponse medinaHotel,
        HotelResponse meccaHotel,
        BigDecimal supplement,
        BigDecimal startingPrice) {}
