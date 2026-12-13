package com.omraty.backend.controller;

import com.omraty.backend.dto.request.CreateHotelOptionRequest;
import com.omraty.backend.dto.request.UpdateHotelOptionRequest;
import com.omraty.backend.dto.response.AdminHotelOptionResponse;
import com.omraty.backend.mapper.HotelOptionMapper;
import com.omraty.backend.service.HotelOptionService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Gestion admin des options d'hôtels des départs de l'offre (voir HotelOptionService, migration
 * V73). Réservé aux comptes ROLE_ADMIN (préfixe /admin/**, voir SecurityConfig). Supprimer une
 * option ne touche pas aux réservations passées, qui gardent une copie des hôtels choisis.
 */
@RestController
@RequestMapping("/admin/hotel-options")
public class AdminHotelOptionController {

    private final HotelOptionService hotelOptionService;

    public AdminHotelOptionController(HotelOptionService hotelOptionService) {
        this.hotelOptionService = hotelOptionService;
    }

    @GetMapping
    public ResponseEntity<List<AdminHotelOptionResponse>> listHotelOptions() {
        return ResponseEntity.ok(
                HotelOptionMapper.toAdminResponseList(hotelOptionService.getAllOptions()));
    }

    @PostMapping
    public ResponseEntity<AdminHotelOptionResponse> createHotelOption(
            @Valid @RequestBody CreateHotelOptionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(
                        HotelOptionMapper.toAdminResponse(
                                hotelOptionService.createOption(
                                        request.packageId(),
                                        request.medinaHotelId(),
                                        request.meccaHotelId(),
                                        request.startingPrice(),
                                        request.enabled(),
                                        request.displayOrder())));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<AdminHotelOptionResponse> updateHotelOption(
            @PathVariable long id, @RequestBody UpdateHotelOptionRequest request) {
        return ResponseEntity.ok(
                HotelOptionMapper.toAdminResponse(
                        hotelOptionService.updateOption(
                                id,
                                request.packageId(),
                                request.medinaHotelId(),
                                request.meccaHotelId(),
                                request.startingPrice(),
                                request.enabled(),
                                request.displayOrder())));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteHotelOption(@PathVariable long id) {
        hotelOptionService.deleteOption(id);
        return ResponseEntity.noContent().build();
    }
}
