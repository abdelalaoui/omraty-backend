package com.omraty.backend.dto.request;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.Map;

/** POST /admin/hotel-options (voir HotelOptionService.createOption). */
public record CreateHotelOptionRequest(
        @NotNull(message = "Le départ est requis") Long packageId,
        @NotNull(message = "L'hôtel de Médine est requis") Long medinaHotelId,
        @NotNull(message = "L'hôtel de La Mecque est requis") Long meccaHotelId,
        // Optionnels : active et ordre 0 par défaut.
        Boolean enabled,
        Integer displayOrder,
        // Prix des chambres de cette option : id de la carte de l'offre -> prix.
        Map<Long, BigDecimal> prices) {}
