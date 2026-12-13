package com.omraty.backend.mapper;

import com.omraty.backend.dto.response.AdminHotelOptionResponse;
import com.omraty.backend.dto.response.HotelOptionResponse;
import com.omraty.backend.entities.HotelOption;
import com.omraty.backend.service.HotelOptionService.HotelOptionView;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public final class HotelOptionMapper {

    private HotelOptionMapper() {}

    public static HotelOptionResponse toResponse(HotelOptionView view) {
        return new HotelOptionResponse(
                view.option().id(),
                HotelMapper.toResponse(view.medinaHotel()),
                HotelMapper.toResponse(view.meccaHotel()),
                view.startingPrice());
    }

    public static List<HotelOptionResponse> toResponseList(List<HotelOptionView> views) {
        return views.stream().map(HotelOptionMapper::toResponse).toList();
    }

    public static AdminHotelOptionResponse toAdminResponse(
            HotelOption option, Map<Long, BigDecimal> prices) {
        return new AdminHotelOptionResponse(
                option.id(),
                option.packageId(),
                option.medinaHotelId(),
                option.meccaHotelId(),
                option.enabled(),
                option.displayOrder(),
                prices,
                option.createdAt(),
                option.updatedAt());
    }

    public static List<AdminHotelOptionResponse> toAdminResponseList(
            List<HotelOption> options, Map<Long, Map<Long, BigDecimal>> prices) {
        return options.stream()
                .map(option -> toAdminResponse(option, prices.getOrDefault(option.id(), Map.of())))
                .toList();
    }
}
