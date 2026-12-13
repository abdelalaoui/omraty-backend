package com.omraty.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.omraty.backend.entities.Hotel;
import com.omraty.backend.entities.HotelOption;
import com.omraty.backend.entities.OfferFormula;
import com.omraty.backend.entities.PromoPackage;
import com.omraty.backend.entities.enums.HotelCity;
import com.omraty.backend.entities.enums.OfferFormulaAction;
import com.omraty.backend.entities.enums.OfferParty;
import com.omraty.backend.exception.HotelOptionException;
import com.omraty.backend.repository.HotelOptionRepository;
import com.omraty.backend.repository.HotelRepository;
import com.omraty.backend.repository.OfferFormulaRepository;
import com.omraty.backend.service.HotelOptionService.HotelOptionView;
import com.omraty.backend.service.HotelOptionService.ResolvedHotelOption;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HotelOptionServiceTest {

    @Mock private HotelOptionRepository hotelOptionRepository;
    @Mock private HotelRepository hotelRepository;
    @Mock private OfferFormulaRepository offerFormulaRepository;
    @Mock private PromoPackageService promoPackageService;

    private static final Hotel MEDINA_HOTEL =
            new Hotel(2L, "Tayba", "Médine", HotelCity.MEDINA, 4, BigDecimal.ONE, "", "", "");
    private static final Hotel MECCA_HOTEL =
            new Hotel(3L, "Palestine", "La Mecque", HotelCity.MECCA, 4, BigDecimal.ONE, "", "", "");

    private HotelOptionService service() {
        return new HotelOptionService(
                hotelOptionRepository,
                hotelRepository,
                offerFormulaRepository,
                promoPackageService);
    }

    private static HotelOption option(long packageId, boolean enabled) {
        return new HotelOption(
                7L, packageId, 2L, 3L, enabled, 0, LocalDateTime.now(), LocalDateTime.now());
    }

    private static OfferFormula formula(long id, OfferFormulaAction action, Integer capacity) {
        return new OfferFormula(
                id, OfferParty.ALONE, action, capacity, "fr", null, null, 0, true, null);
    }

    @Test
    void resolveForBooking_withoutOption_returnsEmpty() {
        assertThat(service().resolveForBooking(1L, null)).isEmpty();
    }

    @Test
    void resolveForBooking_withOptionOfAnotherPackage_isRefused() {
        when(hotelOptionRepository.findById(7L)).thenReturn(Optional.of(option(2L, true)));

        assertThatThrownBy(() -> service().resolveForBooking(1L, 7L))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
    }

    @Test
    void resolveForBooking_withDisabledOption_isRefused() {
        when(hotelOptionRepository.findById(7L)).thenReturn(Optional.of(option(1L, false)));

        assertThatThrownBy(() -> service().resolveForBooking(1L, 7L))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
    }

    @Test
    void resolveForBooking_withValidOption_returnsItsHotels() {
        when(hotelOptionRepository.findById(7L)).thenReturn(Optional.of(option(1L, true)));
        when(hotelRepository.findById(2L)).thenReturn(Optional.of(MEDINA_HOTEL));
        when(hotelRepository.findById(3L)).thenReturn(Optional.of(MECCA_HOTEL));

        Optional<ResolvedHotelOption> resolved = service().resolveForBooking(1L, 7L);

        assertThat(resolved).isPresent();
        assertThat(resolved.get().meccaHotel().name()).isEqualTo("Palestine");
    }

    @Test
    void getPricesForBooking_returnsTheOptionPrices() {
        when(hotelOptionRepository.findById(7L)).thenReturn(Optional.of(option(1L, true)));
        when(hotelOptionRepository.findPrices(7L))
                .thenReturn(Map.of(10L, new BigDecimal("115000")));

        assertThat(service().getPricesForBooking(1L, 7L))
                .containsEntry(10L, new BigDecimal("115000"));
    }

    @Test
    void getPricesForBooking_withOptionOfAnotherPackage_isRefused() {
        when(hotelOptionRepository.findById(7L)).thenReturn(Optional.of(option(2L, true)));

        assertThatThrownBy(() -> service().getPricesForBooking(1L, 7L))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
    }

    @Test
    void getOptionsForPackage_startingPriceIsCheapestRoomOfTheOptionPerPerson() {
        when(offerFormulaRepository.findAll())
                .thenReturn(
                        List.of(
                                formula(10L, OfferFormulaAction.SHARED_BED, 5),
                                formula(11L, OfferFormulaAction.FAMILY_ROOM, 2)));
        when(hotelOptionRepository.findEnabledByPackage(1L)).thenReturn(List.of(option(1L, true)));
        when(hotelOptionRepository.findPrices(7L))
                .thenReturn(
                        Map.of(
                                10L, new BigDecimal("115000"), // un lit
                                11L, new BigDecimal("200000"))); // chambre de 2 : 100 000 / pers.
        when(hotelRepository.findById(2L)).thenReturn(Optional.of(MEDINA_HOTEL));
        when(hotelRepository.findById(3L)).thenReturn(Optional.of(MECCA_HOTEL));

        List<HotelOptionView> views = service().getOptionsForPackage(1L);

        assertThat(views).hasSize(1);
        assertThat(views.get(0).startingPrice()).isEqualByComparingTo(new BigDecimal("100000"));
    }

    @Test
    void getOptionsForPackage_withoutPrices_hasNoStartingPrice() {
        when(offerFormulaRepository.findAll())
                .thenReturn(List.of(formula(10L, OfferFormulaAction.SHARED_BED, 5)));
        when(hotelOptionRepository.findEnabledByPackage(1L)).thenReturn(List.of(option(1L, true)));
        when(hotelOptionRepository.findPrices(7L)).thenReturn(Map.of());
        when(hotelRepository.findById(2L)).thenReturn(Optional.of(MEDINA_HOTEL));
        when(hotelRepository.findById(3L)).thenReturn(Optional.of(MECCA_HOTEL));

        assertThat(service().getOptionsForPackage(1L).get(0).startingPrice()).isNull();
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
        assertThatThrownBy(() -> service().createOption(1L, 3L, 3L, true, 0, Map.of()))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
    }

    @Test
    void createOption_withPackageOutsideTheOffer_isRefused() {
        when(promoPackageService.getAllPromoPackages()).thenReturn(List.of());

        assertThatThrownBy(() -> service().createOption(1L, 2L, 3L, true, 0, Map.of()))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
    }

    @Test
    void updateOption_savesRoomPricesAndRemovesClearedOnes() {
        when(hotelOptionRepository.update(7L, null, null, null, null, null))
                .thenReturn(Optional.of(option(1L, true)));
        when(offerFormulaRepository.findById(10L))
                .thenReturn(Optional.of(formula(10L, OfferFormulaAction.SHARED_BED, 5)));
        Map<Long, BigDecimal> prices = new java.util.HashMap<>();
        prices.put(10L, new BigDecimal("115000"));
        prices.put(11L, null);

        service().updateOption(7L, null, null, null, null, null, prices);

        verify(hotelOptionRepository).upsertPrice(7L, 10L, new BigDecimal("115000"));
        verify(hotelOptionRepository).deletePrice(7L, 11L);
    }

    @Test
    void updateOption_withPriceOnContactCard_isRefused() {
        when(hotelOptionRepository.update(7L, null, null, null, null, null))
                .thenReturn(Optional.of(option(1L, true)));
        when(offerFormulaRepository.findById(12L))
                .thenReturn(Optional.of(formula(12L, OfferFormulaAction.CONTACT, null)));

        assertThatThrownBy(
                        () ->
                                service()
                                        .updateOption(
                                                7L,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                Map.of(12L, new BigDecimal("1000"))))
                .isInstanceOf(HotelOptionException.InvalidHotelOptionRequestException.class);
        verify(hotelOptionRepository, never()).upsertPrice(anyLong(), anyLong(), any());
    }
}
