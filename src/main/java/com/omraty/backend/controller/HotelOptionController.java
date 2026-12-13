package com.omraty.backend.controller;

import com.omraty.backend.dto.response.HotelOptionResponse;
import com.omraty.backend.mapper.HotelOptionMapper;
import com.omraty.backend.service.HotelOptionService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Options d'hôtels d'un départ de l'offre, pour l'écran des hôtels de l'app (entre les conditions
 * et « خدماتنا », voir HotelOptionService). Public comme les cartes de l'offre (voir
 * SecurityConfig) : vide si le départ n'a pas d'option, l'app saute alors l'écran.
 */
@RestController
public class HotelOptionController {

    private final HotelOptionService hotelOptionService;

    public HotelOptionController(HotelOptionService hotelOptionService) {
        this.hotelOptionService = hotelOptionService;
    }

    @GetMapping("/promo-packages/{packageId}/hotel-options")
    public ResponseEntity<List<HotelOptionResponse>> listHotelOptions(
            @PathVariable long packageId) {
        return ResponseEntity.ok(
                HotelOptionMapper.toResponseList(
                        hotelOptionService.getOptionsForPackage(packageId)));
    }
}
