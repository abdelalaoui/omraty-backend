package com.omraty.backend.mapper;

import com.omraty.backend.dto.response.AdminHotelOptionResponse;
import com.omraty.backend.dto.response.HotelOptionResponse;
import com.omraty.backend.entities.HotelOption;
import com.omraty.backend.service.HotelOptionService.HotelOptionView;
import java.util.List;

public final class HotelOptionMapper {

    private HotelOptionMapper() {}

    public static HotelOptionResponse toResponse(HotelOptionView view) {
        return new HotelOptionResponse(
                view.option().id(),
                HotelMapper.toResponse(view.medinaHotel()),
                HotelMapper.toResponse(view.meccaHotel()),
                view.option().supplement(),
                view.startingPrice());
    }

    public static List<HotelOptionResponse> toResponseList(List<HotelOptionView> views) {
        return views.stream().map(HotelOptionMapper::toResponse).toList();
    }

    public static AdminHotelOptionResponse toAdminResponse(HotelOption option) {
        return new AdminHotelOptionResponse(
                option.id(),
                option.packageId(),
                option.medinaHotelId(),
                option.meccaHotelId(),
                option.supplement(),
                option.enabled(),
                option.displayOrder(),
                option.createdAt(),
                option.updatedAt());
    }

    public static List<AdminHotelOptionResponse> toAdminResponseList(List<HotelOption> options) {
        return options.stream().map(HotelOptionMapper::toAdminResponse).toList();
    }
}
