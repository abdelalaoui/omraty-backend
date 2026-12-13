package com.omraty.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.omraty.backend.entities.Hotel;
import com.omraty.backend.entities.HotelOption;
import com.omraty.backend.entities.PromoPackage;
import com.omraty.backend.entities.enums.HotelCity;
import com.omraty.backend.exception.HotelOptionException;
import com.omraty.backend.repository.HotelOptionRepository;
import com.omraty.backend.repository.HotelRepository;
import com.omraty.backend.service.HotelOptionService.HotelOptionView;
import com.omraty.backend.service.HotelOptionService.ResolvedHotelOption;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HotelOptionServiceTest {

    @Mock private HotelOptionRepository hotelOptionRepository;
    @Mock private HotelRepository hotelRepository;
    @Mock private PromoPackageService promoPackageService;

    private static final Hotel MEDINA_HOTEL =
            new Hotel(2L, "Tayba", "Médine", HotelCity.MEDINA, 4, BigDecimal.ONE, "", "", "");
    private static final Hotel MECCA_HOTEL =
            new Hotel(3L, "Palestine", "La Mecque", HotelCity.MECCA, 4, BigDecimal.ONE, "", "", "");

    private HotelOptionService service() {
        return new HotelOptionService(hotelOptionRepository, hotelRepository, promoPackageService);
    }

    private static HotelOption option(long packageId, boolean enabled, String startingPrice) {
        return new HotelOption(
                7L,
                packageId,
                2L,
                3L,
                new BigDecimal(startingPrice),
                enabled,
                0,
                LocalDateTime.now(),
                LocalDateTime.now());
    }

    @Test
    void resolveForBooking_withoutOption_returnsEmpty() {
        assertThat(service().resolveForBooking(1L, null)).isEmpty();
    }

    @Test
    void resolveForBooking_withOptionOfAnotherPackage_isRefused() {
        when(hotelOptionRepository.findById(7L)).thenReturn(Optional.of(option(2L, true, "0")));

        assertThatThrownBy(() -> service().resolveForBooking(1L, 7L))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
    }

    @Test
    void resolveForBooking_withDisabledOption_isRefused() {
        when(hotelOptionRepository.findById(7L)).thenReturn(Optional.of(option(1L, false, "0")));

        assertThatThrownBy(() -> service().resolveForBooking(1L, 7L))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
    }

    @Test
    void resolveForBooking_withValidOption_returnsItsHotels() {
        when(hotelOptionRepository.findById(7L)).thenReturn(Optional.of(option(1L, true, "0")));
        when(hotelRepository.findById(2L)).thenReturn(Optional.of(MEDINA_HOTEL));
        when(hotelRepository.findById(3L)).thenReturn(Optional.of(MECCA_HOTEL));

        Optional<ResolvedHotelOption> resolved = service().resolveForBooking(1L, 7L);

        assertThat(resolved).isPresent();
        assertThat(resolved.get().meccaHotel().name()).isEqualTo("Palestine");
    }

    @Test
    void getOptionsForPackage_returnsOptionsWithTheirHotelsAndManualPrice() {
        when(hotelOptionRepository.findEnabledByPackage(1L))
                .thenReturn(List.of(option(1L, true, "115000")));
        when(hotelRepository.findById(2L)).thenReturn(Optional.of(MEDINA_HOTEL));
        when(hotelRepository.findById(3L)).thenReturn(Optional.of(MECCA_HOTEL));

        List<HotelOptionView> views = service().getOptionsForPackage(1L);

        assertThat(views).hasSize(1);
        assertThat(views.get(0).meccaHotel().name()).isEqualTo("Palestine");
        assertThat(views.get(0).option().startingPrice())
                .isEqualByComparingTo(new BigDecimal("115000"));
    }

    @Test
    void getOptionsForPackage_skipsOptionWhoseHotelWasDeleted() {
        when(hotelOptionRepository.findEnabledByPackage(1L))
                .thenReturn(List.of(option(1L, true, "115000")));
        when(hotelRepository.findById(2L)).thenReturn(Optional.empty());
        when(hotelRepository.findById(3L)).thenReturn(Optional.of(MECCA_HOTEL));

        assertThat(service().getOptionsForPackage(1L)).isEmpty();
    }

    @Test
    void createOption_withHotelInWrongCity_isRefused() {
        when(promoPackageService.getAllPromoPackages())
                .thenReturn(
                        List.of(
                                new PromoPackage(
                                        1L,
                                        "Départ",
                                        40,
                                        LocalDate.now(),
                                        LocalDate.now(),
                                        null,
                                        true,
                                        0)));
        when(hotelRepository.findById(3L)).thenReturn(Optional.of(MECCA_HOTEL));

        // L'hôtel 3 est à La Mecque : refusé comme hôtel de Médine.
        assertThatThrownBy(() -> service().createOption(1L, 3L, 3L, BigDecimal.ZERO, true, 0))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
    }

    @Test
    void createOption_withPackageOutsideTheOffer_isRefused() {
        when(promoPackageService.getAllPromoPackages()).thenReturn(List.of());

        assertThatThrownBy(() -> service().createOption(1L, 2L, 3L, BigDecimal.ZERO, true, 0))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
    }
}
