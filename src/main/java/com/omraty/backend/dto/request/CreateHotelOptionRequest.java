package com.omraty.backend.dto.request;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** POST /admin/hotel-options (voir HotelOptionService.createOption). */
public record CreateHotelOptionRequest(
        @NotNull(message = "Le départ est requis") Long packageId,
        @NotNull(message = "L'hôtel de Médine est requis") Long medinaHotelId,
        @NotNull(message = "L'hôtel de La Mecque est requis") Long meccaHotelId,
        // Optionnels : sans prix affiché, active et ordre 0 par défaut.
        BigDecimal startingPrice,
        Boolean enabled,
        Integer displayOrder) {}
