package com.omraty.backend.controller;

import com.omraty.backend.dto.request.CreateHotelOptionRequest;
import com.omraty.backend.dto.request.UpdateHotelOptionRequest;
import com.omraty.backend.dto.response.AdminHotelOptionResponse;
import com.omraty.backend.entities.HotelOption;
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
 * V73, V74), avec les prix des chambres propres à chaque option. Réservé aux comptes ROLE_ADMIN
 * (préfixe /admin/**, voir SecurityConfig). Supprimer une option ne touche pas aux réservations
 * passées, qui gardent une copie des hôtels choisis.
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
                HotelOptionMapper.toAdminResponseList(
                        hotelOptionService.getAllOptions(), hotelOptionService.getAllPrices()));
    }

    @PostMapping
    public ResponseEntity<AdminHotelOptionResponse> createHotelOption(
            @Valid @RequestBody CreateHotelOptionRequest request) {
        HotelOption created =
                hotelOptionService.createOption(
                        request.packageId(),
                        request.medinaHotelId(),
                        request.meccaHotelId(),
                        request.enabled(),
                        request.displayOrder(),
                        request.prices());
        return ResponseEntity.status(HttpStatus.CREATED).body(toAdminResponse(created));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<AdminHotelOptionResponse> updateHotelOption(
            @PathVariable long id, @RequestBody UpdateHotelOptionRequest request) {
        HotelOption updated =
                hotelOptionService.updateOption(
                        id,
                        request.packageId(),
                        request.medinaHotelId(),
                        request.meccaHotelId(),
                        request.enabled(),
                        request.displayOrder(),
                        request.prices());
        return ResponseEntity.ok(toAdminResponse(updated));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteHotelOption(@PathVariable long id) {
        hotelOptionService.deleteOption(id);
        return ResponseEntity.noContent().build();
    }

    private AdminHotelOptionResponse toAdminResponse(HotelOption option) {
        return HotelOptionMapper.toAdminResponse(option, hotelOptionService.getPrices(option.id()));
    }
}
