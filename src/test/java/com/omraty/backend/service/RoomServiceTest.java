package com.omraty.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.omraty.backend.entities.Bed;
import com.omraty.backend.entities.BookingPayment;
import com.omraty.backend.entities.FamilyMember;
import com.omraty.backend.entities.HotelOption;
import com.omraty.backend.entities.OfferFormula;
import com.omraty.backend.entities.OmraPackage;
import com.omraty.backend.entities.Room;
import com.omraty.backend.entities.User;
import com.omraty.backend.entities.enums.OfferFormulaAction;
import com.omraty.backend.entities.enums.OfferParty;
import com.omraty.backend.entities.enums.PaymentPlan;
import com.omraty.backend.entities.enums.PaymentStatus;
import com.omraty.backend.exception.BookingPaymentException;
import com.omraty.backend.exception.PackageException;
import com.omraty.backend.exception.PromoPackageException;
import com.omraty.backend.exception.RoomException;
import com.omraty.backend.repository.AuthRepository;
import com.omraty.backend.repository.BedRepository;
import com.omraty.backend.repository.PackageRepository;
import com.omraty.backend.repository.RoomRepository;
import com.omraty.backend.service.HotelOptionService.ResolvedHotelOption;
import com.omraty.backend.service.OfferFormulaService.PricedOfferFormula;
import com.omraty.backend.service.RoomService.FamilyItem;
import com.omraty.backend.service.RoomService.RoomGroupItem;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

@ExtendWith(MockitoExtension.class)
class RoomServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final BookingPayment PAYMENT_STUB =
            new BookingPayment(
                    1L,
                    null,
                    null,
                    null,
                    PaymentPlan.FULL,
                    PaymentStatus.PENDING,
                    BigDecimal.TEN,
                    "CODE123",
                    "txn-1",
                    "+22890000000",
                    LocalDateTime.now().plusMinutes(15),
                    LocalDateTime.now());

    @Mock private RoomRepository roomRepository;
    @Mock private BedRepository bedRepository;
    @Mock private PackageRepository packageRepository;
    @Mock private BookingPaymentService bookingPaymentService;
    @Mock private AuthRepository authRepository;
    @Mock private PromoPackageService promoPackageService;
    @Mock private OfferFormulaService offerFormulaService;
    @Mock private FamilyMemberService familyMemberService;
    @Mock private HotelOptionService hotelOptionService;

    private RoomService roomService() {
        return new RoomService(
                roomRepository,
                bedRepository,
                packageRepository,
                new PackageCapacityService(roomRepository),
                bookingPaymentService,
                authRepository,
                promoPackageService,
                offerFormulaService,
                familyMemberService,
                hotelOptionService);
    }

    @Test
    void reserveBed_withInvalidType_throwsException() {
        assertThatThrownBy(() -> roomService().reserveBed(2, 1L, USER_ID, PaymentPlan.FULL))
                .isInstanceOf(RoomException.InvalidRoomTypeException.class);
    }

    @Test
    void reserveBed_whenPackageNotFound_throwsException() {
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> roomService().reserveBed(5, 1L, USER_ID, PaymentPlan.FULL))
                .isInstanceOf(PackageException.PackageNotFoundException.class);
    }

    @Test
    void reserveBed_whenGroupSizeAlreadyReached_throwsExceptionWithoutTouchingRooms() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 5, null, null)));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(5);

        assertThatThrownBy(() -> roomService().reserveBed(5, 1L, USER_ID, PaymentPlan.FULL))
                .isInstanceOf(RoomException.GroupSizeExceededException.class);

        verify(roomRepository, never()).findOpenRoomForUpdate(1L, 5);
    }

    @Test
    void reserveBed_withOpenRoomAvailable_reservesInExistingRoomWithoutCreatingANewOne() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(3);
        Room openRoom = new Room(10L, 5, 1L, 5, 3, null, LocalDateTime.now());
        when(roomRepository.findOpenRoomForUpdate(1L, 5)).thenReturn(Optional.of(openRoom));
        Bed freeBed = new Bed(100L, 4, false, 10L, null, null);
        when(bedRepository.findFirstUnreservedBedForUpdate(10L)).thenReturn(Optional.of(freeBed));
        when(bedRepository.markReserved(100L, USER_ID))
                .thenReturn(new Bed(100L, 4, true, 10L, USER_ID, LocalDateTime.now()));
        when(bookingPaymentService.createPaymentPlan(
                        null, 100L, PaymentPlan.FULL, null, pkg, USER_ID))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result = roomService().reserveBed(5, 1L, USER_ID, PaymentPlan.FULL);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(bedRepository).markReserved(100L, USER_ID);
        verify(roomRepository, never()).insert(anyInt(), anyLong(), anyInt(), anyInt(), any());
        verify(roomRepository).incrementReservedCount(10L);
    }

    @Test
    void reserveBed_whenNoOpenRoom_opensNewRoomWithFreshBedsThenReservesInIt() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(5);
        when(roomRepository.findOpenRoomForUpdate(1L, 5)).thenReturn(Optional.empty());
        Room newRoom = new Room(20L, 5, 1L, 5, 0, null, LocalDateTime.now());
        when(roomRepository.insert(5, 1L, 5, 0, null)).thenReturn(newRoom);
        Bed freeBed = new Bed(200L, 1, false, 20L, null, null);
        when(bedRepository.findFirstUnreservedBedForUpdate(20L)).thenReturn(Optional.of(freeBed));
        when(bedRepository.markReserved(200L, USER_ID))
                .thenReturn(new Bed(200L, 1, true, 20L, USER_ID, LocalDateTime.now()));
        when(bookingPaymentService.createPaymentPlan(
                        null, 200L, PaymentPlan.FULL, null, pkg, USER_ID))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result = roomService().reserveBed(5, 1L, USER_ID, PaymentPlan.FULL);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(bedRepository).insertBedsForRoom(20L, 5);
        verify(bedRepository).markReserved(200L, USER_ID);
        verify(roomRepository).incrementReservedCount(20L);
    }

    @Test
    void reserveOfferBed_whenPackageNotFound_throwsException() {
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> roomService().reserveOfferBed(1L, USER_ID))
                .isInstanceOf(PackageException.PackageNotFoundException.class);
    }

    @Test
    void reserveBed_onPromoPackage_isRefusedBeforeReservingAnything() {
        PromoPackageException refused =
                new PromoPackageException.PromoPackageNotBookableException("Réservé à l'offre");
        doThrow(refused).when(promoPackageService).ensureNotPromo(1L);

        assertThatThrownBy(() -> roomService().reserveBed(5, 1L, USER_ID, PaymentPlan.FULL))
                .isInstanceOf(PromoPackageException.PromoPackageNotBookableException.class);
        verify(bedRepository, never()).markReserved(anyLong(), any());
    }

    @Test
    void reserveOfferBed_whenGroupSizeAlreadyReached_throwsExceptionWithoutResolvingPrice() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 5, null, null)));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(5);

        assertThatThrownBy(() -> roomService().reserveOfferBed(1L, USER_ID))
                .isInstanceOf(RoomException.GroupSizeExceededException.class);

        verify(offerFormulaService, never()).resolvePrice(anyLong(), any(), any(), anyInt(), any());
    }

    @Test
    void reserveOfferBed_whenOfferNotActive_propagatesExceptionWithoutReservingABed() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 40, null, null)));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(3);
        when(offerFormulaService.resolvePrice(1L, null, OfferFormulaAction.SHARED_BED, 5, null))
                .thenThrow(
                        new BookingPaymentException.PriceNotConfiguredException(
                                "L'offre spéciale n'est pas active actuellement"));

        assertThatThrownBy(() -> roomService().reserveOfferBed(1L, USER_ID))
                .isInstanceOf(BookingPaymentException.PriceNotConfiguredException.class);

        verify(bedRepository, never()).markReserved(anyLong(), any());
    }

    @Test
    void reserveOfferBed_withOpenRoomAvailable_reservesAtOfferPriceInFullPlan() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(3);
        when(offerFormulaService.resolvePrice(1L, null, OfferFormulaAction.SHARED_BED, 5, null))
                .thenReturn(new BigDecimal("45000"));
        Room openRoom = new Room(10L, 5, 1L, 5, 3, null, LocalDateTime.now());
        when(roomRepository.findOpenRoomForUpdate(1L, 5)).thenReturn(Optional.of(openRoom));
        Bed freeBed = new Bed(100L, 4, false, 10L, null, null);
        when(bedRepository.findFirstUnreservedBedForUpdate(10L)).thenReturn(Optional.of(freeBed));
        when(bedRepository.markReserved(100L, USER_ID))
                .thenReturn(new Bed(100L, 4, true, 10L, USER_ID, LocalDateTime.now()));
        when(bookingPaymentService.createOfferPaymentPlan(
                        100L, new BigDecimal("45000"), pkg, USER_ID))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result = roomService().reserveOfferBed(1L, USER_ID);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(bedRepository).markReserved(100L, USER_ID);
        verify(roomRepository).incrementReservedCount(10L);
    }

    @Test
    void reserveOfferBed_withHotelOption_opensARoomOfThatOptionOnly() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(hotelOptionService.resolveForBooking(1L, 7L)).thenReturn(Optional.empty());
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(3);
        when(offerFormulaService.resolvePrice(1L, 1L, OfferFormulaAction.SHARED_BED, 5, 7L))
                .thenReturn(new BigDecimal("115000"));
        // Aucune chambre ouverte pour l'option 7 (celles des autres options ne comptent pas).
        when(roomRepository.findOpenRoomForUpdate(1L, 5, 7L)).thenReturn(Optional.empty());
        Room newRoom = new Room(20L, 5, 1L, 5, 0, null, LocalDateTime.now());
        when(roomRepository.insert(5, 1L, 5, 0, null, 7L)).thenReturn(newRoom);
        Bed freeBed = new Bed(200L, 1, false, 20L, null, null);
        when(bedRepository.findFirstUnreservedBedForUpdate(20L)).thenReturn(Optional.of(freeBed));
        when(bedRepository.markReserved(200L, USER_ID))
                .thenReturn(new Bed(200L, 1, true, 20L, USER_ID, LocalDateTime.now()));
        when(bookingPaymentService.createOfferPaymentPlan(
                        200L, new BigDecimal("115000"), pkg, USER_ID, "MOOV"))
                .thenReturn(PAYMENT_STUB);
        when(bookingPaymentService.attachAcceptedTerms(PAYMENT_STUB, null, null, null))
                .thenReturn(PAYMENT_STUB);

        roomService().reserveOfferBed(1L, USER_ID, "MOOV", null, null, null, 1L, 7L);

        verify(roomRepository, never()).findOpenRoomForUpdate(1L, 5);
        verify(bedRepository).insertBedsForRoom(20L, 5);
        verify(bedRepository).markReserved(200L, USER_ID);
    }

    @Test
    void getRoomsWithBeds_withHotelOption_listsOnlyTheRoomsOfThatOption() {
        when(packageRepository.findById(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 40, null, null)));
        Room optionRoom = new Room(20L, 5, 1L, 5, 2, null, LocalDateTime.now());
        when(roomRepository.findByPackageAndType(1L, 5, 7L)).thenReturn(List.of(optionRoom));
        when(bedRepository.findByRoomIds(List.of(20L))).thenReturn(List.of());

        assertThat(roomService().getRoomsWithBeds(5, 1L, 7L)).hasSize(1);
        verify(roomRepository, never()).findByPackageAndType(1L, 5);
    }

    @Test
    void reserveOfferBed_whenNoOpenRoom_opensNewRoomWithFreshBedsThenReservesInIt() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(5);
        when(offerFormulaService.resolvePrice(1L, null, OfferFormulaAction.SHARED_BED, 5, null))
                .thenReturn(new BigDecimal("45000"));
        when(roomRepository.findOpenRoomForUpdate(1L, 5)).thenReturn(Optional.empty());
        Room newRoom = new Room(20L, 5, 1L, 5, 0, null, LocalDateTime.now());
        when(roomRepository.insert(5, 1L, 5, 0, null)).thenReturn(newRoom);
        Bed freeBed = new Bed(200L, 1, false, 20L, null, null);
        when(bedRepository.findFirstUnreservedBedForUpdate(20L)).thenReturn(Optional.of(freeBed));
        when(bedRepository.markReserved(200L, USER_ID))
                .thenReturn(new Bed(200L, 1, true, 20L, USER_ID, LocalDateTime.now()));
        when(bookingPaymentService.createOfferPaymentPlan(
                        200L, new BigDecimal("45000"), pkg, USER_ID))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result = roomService().reserveOfferBed(1L, USER_ID);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(bedRepository).insertBedsForRoom(20L, 5);
        verify(bedRepository).markReserved(200L, USER_ID);
        verify(roomRepository).incrementReservedCount(20L);
    }

    @Test
    void reserveOfferBeds_withMoreThanOneRoomOfBeds_isRefusedBeforeLockingThePackage() {
        assertThatThrownBy(
                        () ->
                                roomService()
                                        .reserveOfferBeds(
                                                1L, USER_ID, 6, null, null, null, null, null))
                .isInstanceOf(RoomException.InvalidRoomTypeException.class);

        verify(packageRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void reserveOfferBeds_whenGroupSizeWouldBeExceeded_throwsExceptionWithoutReservingABed() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 10, null, null)));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(8);

        assertThatThrownBy(
                        () ->
                                roomService()
                                        .reserveOfferBeds(
                                                1L, USER_ID, 3, null, null, null, null, null))
                .isInstanceOf(RoomException.GroupSizeExceededException.class);

        verify(bedRepository, never()).markReserved(anyLong(), any());
    }

    @Test
    void reserveOfferBeds_withEnoughFreeBedsInOpenRoom_reservesAllThereWithOnePayment() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(2);
        when(offerFormulaService.resolvePrice(1L, null, OfferFormulaAction.FAMILY_ROOM, 5, null))
                .thenReturn(new BigDecimal("45000"));
        Room openRoom = new Room(10L, 5, 1L, 5, 2, null, LocalDateTime.now());
        when(roomRepository.findOpenRoomForUpdate(1L, 5)).thenReturn(Optional.of(openRoom));
        when(bedRepository.findFirstUnreservedBedForUpdate(10L))
                .thenReturn(Optional.of(new Bed(103L, 3, false, 10L, null, null)))
                .thenReturn(Optional.of(new Bed(104L, 4, false, 10L, null, null)));
        when(bedRepository.markReserved(103L, USER_ID))
                .thenReturn(new Bed(103L, 3, true, 10L, USER_ID, LocalDateTime.now()));
        when(bedRepository.markReserved(104L, USER_ID))
                .thenReturn(new Bed(104L, 4, true, 10L, USER_ID, LocalDateTime.now()));
        when(bookingPaymentService.createOfferBedGroupPaymentPlan(
                        List.of(103L, 104L), new BigDecimal("90000"), pkg, USER_ID, "MOOV"))
                .thenReturn(PAYMENT_STUB);
        when(bookingPaymentService.attachAcceptedTerms(PAYMENT_STUB, null, null, null))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result =
                roomService().reserveOfferBeds(1L, USER_ID, 2, "MOOV", null, null, null, null);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(roomRepository, never()).insert(anyInt(), anyLong(), anyInt(), anyInt(), any());
    }

    @Test
    void reserveOfferBeds_whenOpenRoomCannotFitTheFamily_opensNewRoomInsteadOfSplittingIt() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(4);
        when(offerFormulaService.resolvePrice(1L, null, OfferFormulaAction.FAMILY_ROOM, 5, null))
                .thenReturn(new BigDecimal("45000"));
        Room openRoom = new Room(10L, 5, 1L, 5, 4, null, LocalDateTime.now());
        when(roomRepository.findOpenRoomForUpdate(1L, 5)).thenReturn(Optional.of(openRoom));
        Room newRoom = new Room(20L, 5, 1L, 5, 0, null, LocalDateTime.now());
        when(roomRepository.insert(5, 1L, 5, 0, null)).thenReturn(newRoom);
        when(bedRepository.findFirstUnreservedBedForUpdate(20L))
                .thenReturn(Optional.of(new Bed(201L, 1, false, 20L, null, null)))
                .thenReturn(Optional.of(new Bed(202L, 2, false, 20L, null, null)));
        when(bedRepository.markReserved(201L, USER_ID))
                .thenReturn(new Bed(201L, 1, true, 20L, USER_ID, LocalDateTime.now()));
        when(bedRepository.markReserved(202L, USER_ID))
                .thenReturn(new Bed(202L, 2, true, 20L, USER_ID, LocalDateTime.now()));
        when(bookingPaymentService.createOfferBedGroupPaymentPlan(
                        List.of(201L, 202L), new BigDecimal("90000"), pkg, USER_ID, null))
                .thenReturn(PAYMENT_STUB);
        when(bookingPaymentService.attachAcceptedTerms(PAYMENT_STUB, null, null, null))
                .thenReturn(PAYMENT_STUB);

        roomService().reserveOfferBeds(1L, USER_ID, 2, null, null, null, null, null);

        verify(bedRepository).insertBedsForRoom(20L, 5);
        verify(bedRepository, never()).findFirstUnreservedBedForUpdate(10L);
    }

    @Test
    void releaseGroupBedReservation_releasesEachBedAndReopensItsRoom() {
        when(bedRepository.release(401L)).thenReturn(new Bed(401L, 1, false, 10L, null, null));
        when(bedRepository.release(402L)).thenReturn(new Bed(402L, 2, false, 10L, null, null));

        roomService().releaseGroupBedReservation(List.of(401L, 402L));

        verify(roomRepository, times(2)).decrementReservedCount(10L);
    }

    @Test
    void reserveOfferPrivateRoom_createsFullOneSeatRoomAtPrivatePriceWithOfferPayment() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(10);
        when(offerFormulaService.resolvePrice(1L, null, OfferFormulaAction.PRIVATE_ROOM, 1, null))
                .thenReturn(new BigDecimal("80000"));
        Room privateRoom = new Room(30L, 1, 1L, 1, 1, USER_ID, LocalDateTime.now());
        when(roomRepository.insert(1, 1L, 1, 1, USER_ID)).thenReturn(privateRoom);
        when(bookingPaymentService.createOfferRoomPaymentPlan(
                        30L, new BigDecimal("80000"), pkg, USER_ID, "MOOV"))
                .thenReturn(PAYMENT_STUB);
        when(bookingPaymentService.attachAcceptedTerms(PAYMENT_STUB, null, null, null))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result =
                roomService().reserveOfferPrivateRoom(1L, USER_ID, "MOOV", null, null, null, null);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(bedRepository, never()).insertBedsForRoom(anyLong(), anyInt());
    }

    @Test
    void reserveOfferPrivateRoom_withHotelOption_chargesTheOptionPriceAndRecordsIt() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        Optional<ResolvedHotelOption> hotel =
                Optional.of(
                        new ResolvedHotelOption(
                                new HotelOption(
                                        7L,
                                        1L,
                                        2L,
                                        3L,
                                        true,
                                        0,
                                        LocalDateTime.now(),
                                        LocalDateTime.now()),
                                null,
                                null));
        when(hotelOptionService.resolveForBooking(1L, 7L)).thenReturn(hotel);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(10);
        when(offerFormulaService.resolvePrice(1L, null, OfferFormulaAction.PRIVATE_ROOM, 1, 7L))
                .thenReturn(new BigDecimal("95000"));
        Room privateRoom = new Room(30L, 1, 1L, 1, 1, USER_ID, LocalDateTime.now());
        when(roomRepository.insert(1, 1L, 1, 1, USER_ID, 7L)).thenReturn(privateRoom);
        when(bookingPaymentService.createOfferRoomPaymentPlan(
                        30L, new BigDecimal("95000"), pkg, USER_ID, "MOOV"))
                .thenReturn(PAYMENT_STUB);
        when(bookingPaymentService.attachAcceptedTerms(PAYMENT_STUB, null, null, null))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result =
                roomService()
                        .reserveOfferPrivateRoom(1L, USER_ID, "MOOV", null, null, null, null, 7L);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(hotelOptionService).attachToPayment(PAYMENT_STUB.id(), hotel);
    }

    @Test
    void reserveOfferPrivateRoom_whenGroupSizeReached_throwsExceptionWithoutCreatingARoom() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 10, null, null)));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(10);

        assertThatThrownBy(
                        () ->
                                roomService()
                                        .reserveOfferPrivateRoom(
                                                1L, USER_ID, null, null, null, null, null))
                .isInstanceOf(RoomException.GroupSizeExceededException.class);

        verify(roomRepository, never()).insert(anyInt(), anyLong(), anyInt(), anyInt(), any());
    }

    private static OfferFormula familyCard(long id, int capacity) {
        return new OfferFormula(
                id,
                OfferParty.FAMILY,
                OfferFormulaAction.FAMILY_ROOM,
                capacity,
                "fr",
                "en",
                "ar",
                1,
                true,
                null);
    }

    @Test
    void reserveOfferFamily_reservesWholeRoomsAndBedsWithOnePaymentAtTheCardsTotal() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(10);
        when(offerFormulaService.resolveFamilyFormula(1L, 2L, null))
                .thenReturn(new PricedOfferFormula(familyCard(2L, 2), new BigDecimal("150000")));
        when(offerFormulaService.resolveFamilyFormula(1L, 5L, null))
                .thenReturn(new PricedOfferFormula(familyCard(5L, 5), new BigDecimal("115000")));
        when(roomRepository.insert(2, 1L, 2, 2, USER_ID))
                .thenReturn(new Room(40L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now()));
        Room openRoom = new Room(10L, 5, 1L, 5, 0, null, LocalDateTime.now());
        when(roomRepository.findOpenRoomForUpdate(1L, 5)).thenReturn(Optional.of(openRoom));
        when(bedRepository.findFirstUnreservedBedForUpdate(10L))
                .thenReturn(Optional.of(new Bed(101L, 1, false, 10L, null, null)))
                .thenReturn(Optional.of(new Bed(102L, 2, false, 10L, null, null)));
        when(bedRepository.markReserved(101L, USER_ID))
                .thenReturn(new Bed(101L, 1, true, 10L, USER_ID, LocalDateTime.now()));
        when(bedRepository.markReserved(102L, USER_ID))
                .thenReturn(new Bed(102L, 2, true, 10L, USER_ID, LocalDateTime.now()));
        // 1 chambre de 2 (150 000) + 2 lits (2 × 115 000) = 380 000, un seul paiement.
        when(bookingPaymentService.createOfferFamilyGroupPaymentPlan(
                        List.of(40L),
                        List.of(101L, 102L),
                        new BigDecimal("380000"),
                        pkg,
                        USER_ID,
                        "MOOV"))
                .thenReturn(PAYMENT_STUB);
        when(bookingPaymentService.attachAcceptedTerms(PAYMENT_STUB, null, null, null))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result =
                roomService()
                        .reserveOfferFamily(
                                1L,
                                USER_ID,
                                List.of(new FamilyItem(2L, 1), new FamilyItem(5L, 2)),
                                null,
                                null,
                                true,
                                "MOOV",
                                null,
                                null,
                                null);

        assertThat(result).isEqualTo(PAYMENT_STUB);
    }

    @Test
    void reserveOfferFamily_withMembers_validatesThemFirstThenAttachesThemToThePayment() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(0);
        when(offerFormulaService.resolveFamilyFormula(1L, 2L, null))
                .thenReturn(new PricedOfferFormula(familyCard(2L, 2), new BigDecimal("150000")));
        when(roomRepository.insert(2, 1L, 2, 2, USER_ID))
                .thenReturn(new Room(40L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now()));
        when(bookingPaymentService.createOfferFamilyGroupPaymentPlan(
                        List.of(40L), List.of(), new BigDecimal("150000"), pkg, USER_ID, null))
                .thenReturn(PAYMENT_STUB);
        when(bookingPaymentService.attachAcceptedTerms(PAYMENT_STUB, null, null, null))
                .thenReturn(PAYMENT_STUB);
        List<String> nnis = List.of("2222222222");
        List<MultipartFile> photos =
                List.of(new MockMultipartFile("photo", "id.jpg", "image/jpeg", new byte[] {1}));

        roomService()
                .reserveOfferFamily(
                        1L,
                        USER_ID,
                        List.of(new FamilyItem(2L, 1)),
                        nnis,
                        photos,
                        true,
                        null,
                        null,
                        null,
                        null);

        verify(familyMemberService).validateNnis(USER_ID, nnis);
        verify(familyMemberService).addMembersForPayment(USER_ID, 1L, nnis, photos);
        verify(familyMemberService).recordParty(1L, true);
    }

    @Test
    void reserveOfferFamily_withPrivateRoom_createsAOneSeatWholeRoom() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 40, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(0);
        OfferFormula privateRoom =
                new OfferFormula(
                        11L,
                        OfferParty.ALONE,
                        OfferFormulaAction.PRIVATE_ROOM,
                        1,
                        "fr",
                        "en",
                        "ar",
                        2,
                        true,
                        null);
        when(offerFormulaService.resolveFamilyFormula(1L, 11L, null))
                .thenReturn(new PricedOfferFormula(privateRoom, new BigDecimal("80000")));
        when(roomRepository.insert(1, 1L, 1, 1, USER_ID))
                .thenReturn(new Room(45L, 1, 1L, 1, 1, USER_ID, LocalDateTime.now()));
        when(bookingPaymentService.createOfferFamilyGroupPaymentPlan(
                        List.of(45L), List.of(), new BigDecimal("80000"), pkg, USER_ID, null))
                .thenReturn(PAYMENT_STUB);
        when(bookingPaymentService.attachAcceptedTerms(PAYMENT_STUB, null, null, null))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result =
                roomService()
                        .reserveOfferFamily(
                                1L,
                                USER_ID,
                                List.of(new FamilyItem(11L, 1)),
                                null,
                                null,
                                true,
                                null,
                                null,
                                null,
                                null);

        assertThat(result).isEqualTo(PAYMENT_STUB);
    }

    @Test
    void reserveOfferFamily_withSameCardTwice_isRefusedBeforeLockingThePackage() {
        assertThatThrownBy(
                        () ->
                                roomService()
                                        .reserveOfferFamily(
                                                1L,
                                                USER_ID,
                                                List.of(
                                                        new FamilyItem(2L, 1),
                                                        new FamilyItem(2L, 1)),
                                                null,
                                                null,
                                                true,
                                                null,
                                                null,
                                                null,
                                                null))
                .isInstanceOf(RoomException.InvalidRoomTypeException.class);

        verify(packageRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void reserveOfferFamily_whenSeatsExceedGroupSize_throwsWithoutCreatingAnything() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 10, null, null)));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(8);
        when(offerFormulaService.resolveFamilyFormula(1L, 3L, null))
                .thenReturn(new PricedOfferFormula(familyCard(3L, 3), new BigDecimal("200000")));

        assertThatThrownBy(
                        () ->
                                roomService()
                                        .reserveOfferFamily(
                                                1L,
                                                USER_ID,
                                                List.of(new FamilyItem(3L, 1)),
                                                null,
                                                null,
                                                true,
                                                null,
                                                null,
                                                null,
                                                null))
                .isInstanceOf(RoomException.GroupSizeExceededException.class);

        verify(roomRepository, never()).insert(anyInt(), anyLong(), anyInt(), anyInt(), any());
    }

    @Test
    void openSharedRoom_withInvalidType_throwsException() {
        assertThatThrownBy(() -> roomService().openSharedRoom(2, 1L))
                .isInstanceOf(RoomException.InvalidRoomTypeException.class);
    }

    @Test
    void openSharedRoom_whenPackageNotFound_throwsException() {
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> roomService().openSharedRoom(5, 1L))
                .isInstanceOf(PackageException.PackageNotFoundException.class);
    }

    @Test
    void openSharedRoom_withOpenRoomAlreadyExisting_returnsItAsIsWithoutCreatingANewOne() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 5, null, null)));
        Room openRoom = new Room(10L, 5, 1L, 5, 3, null, LocalDateTime.now());
        when(roomRepository.findOpenRoomForUpdate(1L, 5)).thenReturn(Optional.of(openRoom));
        Bed bed = new Bed(100L, 4, false, 10L, null, null);
        when(bedRepository.findByRoomIds(List.of(10L))).thenReturn(List.of(bed));

        RoomWithBeds result = roomService().openSharedRoom(5, 1L);

        assertThat(result.room()).isEqualTo(openRoom);
        assertThat(result.beds()).containsExactly(bed);
        verify(roomRepository, never()).insert(anyInt(), anyLong(), anyInt(), anyInt(), any());
        verify(bedRepository, never()).markReserved(anyLong(), any());
        verify(roomRepository, never()).incrementReservedCount(anyLong());
        // Idempotent : aucune vérification de capacité (groupSize) puisqu'aucune place n'est
        // consommée.
        verify(roomRepository, never()).sumReservedSeatsForPackage(anyLong());
    }

    @Test
    void openSharedRoom_whenNoOpenRoom_opensNewRoomWithFreshUnreservedBeds() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 5, null, null)));
        when(roomRepository.findOpenRoomForUpdate(1L, 5)).thenReturn(Optional.empty());
        Room newRoom = new Room(20L, 5, 1L, 5, 0, null, LocalDateTime.now());
        when(roomRepository.insert(5, 1L, 5, 0, null)).thenReturn(newRoom);
        Bed freeBed = new Bed(200L, 1, false, 20L, null, null);
        when(bedRepository.findByRoomIds(List.of(20L))).thenReturn(List.of(freeBed));

        RoomWithBeds result = roomService().openSharedRoom(5, 1L);

        assertThat(result.room()).isEqualTo(newRoom);
        assertThat(result.beds()).containsExactly(freeBed);
        verify(bedRepository).insertBedsForRoom(20L, 5);
        verify(bedRepository, never()).markReserved(anyLong(), any());
        verify(roomRepository, never()).incrementReservedCount(anyLong());
    }

    @Test
    void purchaseRoom_withInvalidType_throwsException() {
        assertThatThrownBy(() -> roomService().purchaseRoom(5, 1L, USER_ID, PaymentPlan.FULL))
                .isInstanceOf(RoomException.InvalidRoomTypeException.class);
    }

    @Test
    void purchaseRoom_whenWouldExceedGroupSize_throwsException() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 10, null, null)));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(9);

        assertThatThrownBy(() -> roomService().purchaseRoom(2, 1L, USER_ID, PaymentPlan.FULL))
                .isInstanceOf(RoomException.GroupSizeExceededException.class);

        verify(roomRepository, never()).insert(anyInt(), anyLong(), anyInt(), anyInt(), any());
    }

    @Test
    void purchaseRoom_withinGroupSize_createsRoomAlreadyFullAndOwnedByUser() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(6);
        Room purchasedRoom = new Room(30L, 3, 1L, 3, 3, USER_ID, LocalDateTime.now());
        when(roomRepository.insert(3, 1L, 3, 3, USER_ID)).thenReturn(purchasedRoom);
        when(bookingPaymentService.createPaymentPlan(
                        30L, null, PaymentPlan.FULL, null, pkg, USER_ID))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result = roomService().purchaseRoom(3, 1L, USER_ID, PaymentPlan.FULL);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(roomRepository).insert(3, 1L, 3, 3, USER_ID);
    }

    @Test
    void purchaseRoomGroup_withInvalidType_throwsExceptionWithoutLockingPackage() {
        assertThatThrownBy(
                        () ->
                                roomService()
                                        .purchaseRoomGroup(
                                                List.of(new RoomGroupItem(4, 1)),
                                                1L,
                                                USER_ID,
                                                PaymentPlan.FULL))
                .isInstanceOf(RoomException.InvalidRoomTypeException.class);

        verify(packageRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void purchaseRoomGroup_withZeroQuantity_throwsException() {
        assertThatThrownBy(
                        () ->
                                roomService()
                                        .purchaseRoomGroup(
                                                List.of(new RoomGroupItem(2, 0)),
                                                1L,
                                                USER_ID,
                                                PaymentPlan.FULL))
                .isInstanceOf(RoomException.InvalidRoomTypeException.class);
    }

    @Test
    void purchaseRoomGroup_whenWouldExceedGroupSize_throwsExceptionWithoutCreatingAnyRoom() {
        when(packageRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(new OmraPackage(1L, "Omra Test", 4, null, null)));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(0);
        // 1 chambre de 3 + 1 de 2 = 5 places, dépasse le groupSize de 4.
        List<RoomGroupItem> items = List.of(new RoomGroupItem(3, 1), new RoomGroupItem(2, 1));

        assertThatThrownBy(
                        () -> roomService().purchaseRoomGroup(items, 1L, USER_ID, PaymentPlan.FULL))
                .isInstanceOf(RoomException.GroupSizeExceededException.class);

        verify(roomRepository, never()).insert(anyInt(), anyLong(), anyInt(), anyInt(), any());
    }

    @Test
    void purchaseRoomGroup_withMixedTypes_createsEachRoomAndSumsThePrice() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(0);
        when(bookingPaymentService.resolvePrice(3)).thenReturn(new BigDecimal("300"));
        when(bookingPaymentService.resolvePrice(2)).thenReturn(new BigDecimal("200"));
        Room threeRoom = new Room(31L, 3, 1L, 3, 3, USER_ID, LocalDateTime.now());
        Room twoRoom = new Room(32L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now());
        when(roomRepository.insert(3, 1L, 3, 3, USER_ID)).thenReturn(threeRoom);
        when(roomRepository.insert(2, 1L, 2, 2, USER_ID)).thenReturn(twoRoom);
        when(bookingPaymentService.createGroupPaymentPlan(
                        List.of(31L, 32L), PaymentPlan.FULL, new BigDecimal("500"), pkg, USER_ID))
                .thenReturn(PAYMENT_STUB);
        List<RoomGroupItem> items = List.of(new RoomGroupItem(3, 1), new RoomGroupItem(2, 1));

        BookingPayment result =
                roomService().purchaseRoomGroup(items, 1L, USER_ID, PaymentPlan.FULL);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(bedRepository, never()).insertBedsForRoom(anyLong(), anyInt());
    }

    @Test
    void purchaseRoomGroup_withSharedRoomType_createsRoomAndReservesAllItsBedsForTheBuyer() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(packageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(pkg));
        when(roomRepository.sumReservedSeatsForPackage(1L)).thenReturn(0);
        when(bookingPaymentService.resolvePrice(5)).thenReturn(new BigDecimal("500"));
        Room sharedRoom = new Room(40L, 5, 1L, 5, 5, USER_ID, LocalDateTime.now());
        when(roomRepository.insert(5, 1L, 5, 5, USER_ID)).thenReturn(sharedRoom);
        Bed bed1 = new Bed(401L, 1, false, 40L, null, null);
        Bed bed2 = new Bed(402L, 2, false, 40L, null, null);
        when(bedRepository.findByRoomIds(List.of(40L))).thenReturn(List.of(bed1, bed2));
        when(bookingPaymentService.createGroupPaymentPlan(
                        List.of(40L), PaymentPlan.FULL, new BigDecimal("500"), pkg, USER_ID))
                .thenReturn(PAYMENT_STUB);

        BookingPayment result =
                roomService()
                        .purchaseRoomGroup(
                                List.of(new RoomGroupItem(5, 1)), 1L, USER_ID, PaymentPlan.FULL);

        assertThat(result).isEqualTo(PAYMENT_STUB);
        verify(bedRepository).insertBedsForRoom(40L, 5);
        verify(bedRepository).markReserved(401L, USER_ID);
        verify(bedRepository).markReserved(402L, USER_ID);
    }

    @Test
    void releaseGroupReservation_releasesEachRoomAndAnyBedsItHas() {
        // Chambre type 2/3 (30L) : jamais de lits. Chambre type 5 achetée entière (40L) : ses lits
        // doivent aussi être libérés (voir RoomService.insertWholeRoom).
        when(bedRepository.findByRoomIds(List.of(30L))).thenReturn(List.of());
        Bed bed = new Bed(401L, 1, true, 40L, USER_ID, LocalDateTime.now());
        when(bedRepository.findByRoomIds(List.of(40L))).thenReturn(List.of(bed));

        roomService().releaseGroupReservation(List.of(30L, 40L));

        verify(roomRepository).release(30L);
        verify(roomRepository).release(40L);
        verify(bedRepository).release(401L);
    }

    @Test
    void getPurchasesForUser_combinesPurchasedRoomsAndReservedBedsSortedByMostRecent() {
        LocalDateTime older = LocalDateTime.of(2026, 1, 1, 10, 0);
        LocalDateTime newer = LocalDateTime.of(2026, 2, 1, 10, 0);
        Room purchasedRoom = new Room(30L, 3, 1L, 3, 3, USER_ID, older);
        when(roomRepository.findByUserId(USER_ID)).thenReturn(List.of(purchasedRoom));
        Bed reservedBed = new Bed(100L, 4, true, 10L, USER_ID, newer);
        when(bedRepository.findByUserId(USER_ID)).thenReturn(List.of(reservedBed));
        Room sharedRoom = new Room(10L, 5, 2L, 5, 3, null, older);
        when(roomRepository.findByIds(List.of(10L))).thenReturn(List.of(sharedRoom));
        when(packageRepository.findByIds(List.of(1L, 2L)))
                .thenReturn(
                        List.of(
                                new OmraPackage(1L, "Omra Ramadan", 10, null, null),
                                new OmraPackage(2L, "Omra Chaabane", 5, null, null)));
        when(bookingPaymentService.findPaymentsByRoomIds(List.of(30L))).thenReturn(Map.of());
        when(bookingPaymentService.findPaymentsByBedIds(List.of(100L))).thenReturn(Map.of());
        when(bookingPaymentService.findInstallmentsByPaymentIds(List.of())).thenReturn(Map.of());

        List<UserPurchase> purchases = roomService().getPurchasesForUser(USER_ID);

        assertThat(purchases).hasSize(2);
        assertThat(purchases.get(0).bedNumber()).isEqualTo(4);
        assertThat(purchases.get(0).packageLabel()).isEqualTo("Omra Chaabane");
        assertThat(purchases.get(0).createdAt()).isEqualTo(newer);
        assertThat(purchases.get(1).bedNumber()).isNull();
        assertThat(purchases.get(1).packageLabel()).isEqualTo("Omra Ramadan");
        assertThat(purchases.get(1).createdAt()).isEqualTo(older);
    }

    @Test
    void getPurchasesForUser_withNoPurchases_returnsEmptyListWithoutQueryingPackages() {
        when(roomRepository.findByUserId(USER_ID)).thenReturn(List.of());
        when(bedRepository.findByUserId(USER_ID)).thenReturn(List.of());
        when(roomRepository.findByIds(List.of())).thenReturn(List.of());
        when(packageRepository.findByIds(List.of())).thenReturn(List.of());
        when(bookingPaymentService.findPaymentsByRoomIds(List.of())).thenReturn(Map.of());
        when(bookingPaymentService.findPaymentsByBedIds(List.of())).thenReturn(Map.of());
        when(bookingPaymentService.findInstallmentsByPaymentIds(List.of())).thenReturn(Map.of());

        assertThat(roomService().getPurchasesForUser(USER_ID)).isEmpty();
    }

    @Test
    void getAllPurchases_returnsEveryUsersBookingsWithIdAndOwnerPhoneAndNni() {
        UUID otherUserId = UUID.randomUUID();
        LocalDateTime older = LocalDateTime.of(2026, 1, 1, 10, 0);
        LocalDateTime newer = LocalDateTime.of(2026, 2, 1, 10, 0);
        Room purchasedRoom = new Room(30L, 3, 1L, 3, 3, USER_ID, older);
        when(roomRepository.findAllPurchased()).thenReturn(List.of(purchasedRoom));
        Bed reservedBed = new Bed(100L, 4, true, 10L, otherUserId, newer);
        when(bedRepository.findAllReserved()).thenReturn(List.of(reservedBed));
        Room sharedRoom = new Room(10L, 5, 1L, 5, 3, null, older);
        when(roomRepository.findByIds(List.of(10L))).thenReturn(List.of(sharedRoom));
        when(packageRepository.findByIds(List.of(1L)))
                .thenReturn(List.of(new OmraPackage(1L, "Omra Ramadan", 10, null, null)));
        when(bookingPaymentService.findPaymentsByRoomIds(List.of(30L))).thenReturn(Map.of());
        when(bookingPaymentService.findPaymentsByBedIds(List.of(100L))).thenReturn(Map.of());
        when(bookingPaymentService.findInstallmentsByPaymentIds(List.of())).thenReturn(Map.of());
        when(authRepository.findByIds(List.of(otherUserId, USER_ID)))
                .thenReturn(
                        List.of(
                                new User(
                                        USER_ID,
                                        "+22211111111",
                                        null,
                                        null,
                                        "1234567890",
                                        null,
                                        false,
                                        older,
                                        "USER",
                                        null),
                                new User(
                                        otherUserId,
                                        "+22222222222",
                                        null,
                                        null,
                                        null,
                                        null,
                                        false,
                                        older,
                                        "USER",
                                        null)));

        List<AdminPurchase> purchases = roomService().getAllPurchases();

        assertThat(purchases).hasSize(2);
        assertThat(purchases.get(0).id()).isEqualTo("bed-100");
        assertThat(purchases.get(0).userId()).isEqualTo(otherUserId);
        assertThat(purchases.get(0).userPhone()).isEqualTo("+22222222222");
        assertThat(purchases.get(0).userNni()).isNull();
        assertThat(purchases.get(0).purchase().bedNumber()).isEqualTo(4);
        assertThat(purchases.get(1).id()).isEqualTo("room-30");
        assertThat(purchases.get(1).userPhone()).isEqualTo("+22211111111");
        assertThat(purchases.get(1).userNni()).isEqualTo("1234567890");
        assertThat(purchases.get(1).purchase().packageLabel()).isEqualTo("Omra Ramadan");
        assertThat(purchases).allSatisfy(purchase -> assertThat(purchase.party()).isNull());
    }

    @Test
    void getAllPurchases_groupsPlacesPaidTogetherIntoOneBookingWithItsMembers() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 3, 1, 10, 0);
        Room familyRoom = new Room(40L, 3, 1L, 3, 3, USER_ID, createdAt);
        when(roomRepository.findAllPurchased()).thenReturn(List.of(familyRoom));
        Bed secondBed = new Bed(102L, 2, true, 10L, USER_ID, createdAt);
        Bed firstBed = new Bed(101L, 1, true, 10L, USER_ID, createdAt);
        when(bedRepository.findAllReserved()).thenReturn(List.of(secondBed, firstBed));
        when(roomRepository.findByIds(List.of(10L)))
                .thenReturn(List.of(new Room(10L, 5, 1L, 5, 2, null, createdAt)));
        when(packageRepository.findByIds(List.of(1L)))
                .thenReturn(List.of(new OmraPackage(1L, "Omra Ramadan", 10, null, null)));
        when(bookingPaymentService.findPaymentsByRoomIds(List.of(40L)))
                .thenReturn(Map.of(40L, PAYMENT_STUB));
        when(bookingPaymentService.findPaymentsByBedIds(List.of(102L, 101L)))
                .thenReturn(Map.of(101L, PAYMENT_STUB, 102L, PAYMENT_STUB));
        when(bookingPaymentService.findInstallmentsByPaymentIds(any())).thenReturn(Map.of());
        UserPurchasePayment payment = mock(UserPurchasePayment.class);
        when(payment.id()).thenReturn(1L);
        when(bookingPaymentService.toPurchasePayment(PAYMENT_STUB, List.of())).thenReturn(payment);
        when(familyMemberService.findTravelerNnis(any(), any())).thenReturn(Map.of());
        when(authRepository.findByIds(any()))
                .thenReturn(
                        List.of(
                                new User(
                                        USER_ID,
                                        "+22211111111",
                                        null,
                                        null,
                                        "1234567890",
                                        null,
                                        false,
                                        createdAt,
                                        "USER",
                                        null)));
        FamilyMember member =
                new FamilyMember(
                        7L, USER_ID, "2222222222", "identity/m.jpg", false, createdAt, null);
        when(familyMemberService.findMembersByPaymentIds(List.of(1L)))
                .thenReturn(Map.of(1L, List.of(member)));
        when(familyMemberService.findPartiesByPaymentIds(List.of(1L))).thenReturn(Map.of(1L, true));

        List<AdminPurchase> purchases = roomService().getAllPurchases();

        assertThat(purchases).hasSize(1);
        AdminPurchase booking = purchases.get(0);
        assertThat(booking.id()).isEqualTo("payment-1");
        assertThat(booking.userPhone()).isEqualTo("+22211111111");
        assertThat(booking.party().includesOwner()).isTrue();
        assertThat(booking.party().items())
                .extracting(AdminBookingParty.AdminBookingItem::id)
                .containsExactly("room-40", "bed-101", "bed-102");
        assertThat(booking.party().members()).containsExactly(member);
    }

    @Test
    void releaseReservation_withRoomId_releasesTheWholeRoomOnly() {
        roomService().releaseReservation(30L, null, null);

        verify(roomRepository).release(30L);
        verify(bedRepository, never()).release(anyLong());
        verify(roomRepository, never()).decrementReservedCount(anyLong());
    }

    @Test
    void releaseReservation_withBedId_releasesTheBedAndDecrementsItsRoom() {
        when(bedRepository.release(100L))
                .thenReturn(new Bed(100L, 4, false, 10L, null, LocalDateTime.now()));

        roomService().releaseReservation(null, 100L, null);

        verify(bedRepository).release(100L);
        verify(roomRepository).decrementReservedCount(10L);
        verify(roomRepository, never()).release(anyLong());
    }

    @Test
    void releaseReservation_withVipRequestId_isANoOp() {
        roomService().releaseReservation(null, null, 5L);

        verify(roomRepository, never()).release(anyLong());
        verify(bedRepository, never()).release(anyLong());
        verify(roomRepository, never()).decrementReservedCount(anyLong());
    }

    private static int anyInt() {
        return org.mockito.ArgumentMatchers.anyInt();
    }

    private static long anyLong() {
        return org.mockito.ArgumentMatchers.anyLong();
    }

    private static <T> T any() {
        return org.mockito.ArgumentMatchers.any();
    }
}
