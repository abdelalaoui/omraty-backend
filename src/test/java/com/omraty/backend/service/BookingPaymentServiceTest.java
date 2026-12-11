package com.omraty.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omraty.backend.dto.response.AdminInvoiceResponse;
import com.omraty.backend.dto.response.PaymentStatusResponse;
import com.omraty.backend.entities.Bed;
import com.omraty.backend.entities.BookingInstallment;
import com.omraty.backend.entities.BookingPayment;
import com.omraty.backend.entities.BookingTerm;
import com.omraty.backend.entities.OmraPackage;
import com.omraty.backend.entities.PaymentMethod;
import com.omraty.backend.entities.Room;
import com.omraty.backend.entities.ServiceTier;
import com.omraty.backend.entities.User;
import com.omraty.backend.entities.VipRequest;
import com.omraty.backend.entities.enums.PaymentPlan;
import com.omraty.backend.entities.enums.PaymentStatus;
import com.omraty.backend.entities.enums.ServiceTierType;
import com.omraty.backend.entities.enums.VipRequestStatus;
import com.omraty.backend.exception.BookingPaymentException;
import com.omraty.backend.exception.BookingTermException;
import com.omraty.backend.exception.PaymentMethodException;
import com.omraty.backend.payment.PaymentGatewayClient;
import com.omraty.backend.payment.PaymentGatewayResult;
import com.omraty.backend.payment.PaymentReferenceGenerator;
import com.omraty.backend.repository.AgencyCodeRepository;
import com.omraty.backend.repository.AuthRepository;
import com.omraty.backend.repository.BedRepository;
import com.omraty.backend.repository.BookingInstallmentRepository;
import com.omraty.backend.repository.BookingPaymentRepository;
import com.omraty.backend.repository.CustomOfferRepository;
import com.omraty.backend.repository.PackageRepository;
import com.omraty.backend.repository.RoomRepository;
import com.omraty.backend.repository.ServiceTierRepository;
import com.omraty.backend.repository.VipRequestRepository;
import com.omraty.backend.storage.FileStorageService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BookingPaymentServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID ADMIN_ID = UUID.randomUUID();

    @Mock private ServiceTierRepository serviceTierRepository;
    @Mock private BookingPaymentRepository bookingPaymentRepository;
    @Mock private BookingInstallmentRepository bookingInstallmentRepository;
    @Mock private AuthRepository authRepository;
    @Mock private PaymentGatewayClient paymentGatewayClient;
    @Mock private RoomRepository roomRepository;
    @Mock private BedRepository bedRepository;
    @Mock private VipRequestRepository vipRequestRepository;
    @Mock private NotificationService notificationService;
    @Mock private InvoiceService invoiceService;
    @Mock private FileStorageService fileStorageService;
    @Mock private AppSettingService appSettingService;
    @Mock private BookingTermService bookingTermService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    @Mock private PaymentMethodService paymentMethodService;
    @Mock private PaymentReferenceGenerator paymentReferenceGenerator;
    @Mock private PackageRepository packageRepository;
    @Mock private FamilyMemberService familyMemberService;
    @Mock private CustomOfferRepository customOfferRepository;
    @Mock private AgencyCodeRepository agencyCodeRepository;

    private BookingPaymentService bookingPaymentService() {
        return new BookingPaymentService(
                serviceTierRepository,
                bookingPaymentRepository,
                bookingInstallmentRepository,
                authRepository,
                paymentGatewayClient,
                roomRepository,
                bedRepository,
                vipRequestRepository,
                notificationService,
                invoiceService,
                fileStorageService,
                appSettingService,
                paymentMethodService,
                paymentReferenceGenerator,
                packageRepository,
                bookingTermService,
                objectMapper,
                familyMemberService,
                customOfferRepository,
                agencyCodeRepository,
                "BANKILY");
    }

    private User user(String phone) {
        return new User(
                USER_ID, phone, "hash", "M", null, null, false, LocalDateTime.now(), "USER", null);
    }

    private ServiceTier roomTier(int capacity, BigDecimal price) {
        return new ServiceTier(
                1L,
                ServiceTierType.ROOM,
                capacity,
                price,
                "Chambre",
                "Room",
                "غرفة",
                1,
                true,
                false,
                LocalDateTime.now());
    }

    @Test
    void resolvePrice_whenNoTierForCapacity_throwsException() {
        when(serviceTierRepository.findRoomTierByCapacity(5)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().resolvePrice(5))
                .isInstanceOf(BookingPaymentException.PriceNotConfiguredException.class);
    }

    @Test
    void resolvePrice_whenPriceNotSet_throwsException() {
        when(serviceTierRepository.findRoomTierByCapacity(5))
                .thenReturn(Optional.of(roomTier(5, null)));

        assertThatThrownBy(() -> bookingPaymentService().resolvePrice(5))
                .isInstanceOf(BookingPaymentException.PriceNotConfiguredException.class);
    }

    @Test
    void resolvePrice_returnsTierPrice() {
        when(serviceTierRepository.findRoomTierByCapacity(2))
                .thenReturn(Optional.of(roomTier(2, new BigDecimal("90000"))));

        assertThat(bookingPaymentService().resolvePrice(2)).isEqualByComparingTo("90000");
    }

    @Test
    void createPaymentPlan_full_appliesDiscountAndInsertsSinglePaymentWithoutInstallments() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        // 5% de réduction (voir migration V41) : 90000 -> 85500.00.
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(new BigDecimal("5"));
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("85500.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("85500.00")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(15);
        when(paymentGatewayClient.createPayment(
                        "+22890000000", new BigDecimal("85500.00"), "booking-payment-10"))
                .thenReturn(new PaymentGatewayResult("CODE123", "txn-1", expiresAt));
        BookingPayment withGateway =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("85500.00"),
                        "CODE123",
                        "txn-1",
                        "+22890000000",
                        expiresAt,
                        null);
        when(bookingPaymentRepository.attachGatewayResult(
                        10L, "CODE123", "txn-1", "+22890000000", expiresAt))
                .thenReturn(withGateway);

        BookingPayment result =
                bookingPaymentService()
                        .createPaymentPlan(
                                30L, null, PaymentPlan.FULL, new BigDecimal("90000"), pkg, USER_ID);

        assertThat(result).isEqualTo(withGateway);
        verify(bookingInstallmentRepository, never())
                .insert(anyLongV(), anyIntV(), any(), any(), any());
    }

    private BookingTerm term(long id, String textAr) {
        return new BookingTerm(
                id, textAr, null, null, 1, true, LocalDateTime.now(), LocalDateTime.now());
    }

    @Test
    void createPaymentPlan_withTerms_whenVersionMatches_attachesSnapshotFromRequestedIds() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(BigDecimal.ZERO);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("90000.00")), anyString()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE123", "txn-1", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(
                        anyLongV(), anyString(), anyString(), anyString(), any()))
                .thenReturn(inserted);
        when(bookingTermService.getCurrentVersion()).thenReturn("v1");
        when(bookingTermService.findByIds(List.of(1L))).thenReturn(List.of(term(1L, "شرط 1")));
        BookingPayment withTerms =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        "v1",
                        LocalDateTime.now(),
                        "[{\"id\":1,\"text\":\"شرط 1\"}]");
        when(bookingPaymentRepository.attachAcceptedTerms(
                        eq(10L), eq("v1"), eq("[{\"id\":1,\"text\":\"شرط 1\"}]")))
                .thenReturn(withTerms);

        BookingPayment result =
                bookingPaymentService()
                        .createPaymentPlan(
                                30L,
                                null,
                                PaymentPlan.FULL,
                                new BigDecimal("90000"),
                                pkg,
                                USER_ID,
                                "v1",
                                List.of(1L),
                                "ar");

        assertThat(result).isEqualTo(withTerms);
        verify(bookingTermService, never()).getActiveTerms();
    }

    @Test
    void createPaymentPlan_withTerms_whenVersionMismatches_throwsConflictWithoutAttaching() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(BigDecimal.ZERO);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("90000.00")), anyString()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE123", "txn-1", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(
                        anyLongV(), anyString(), anyString(), anyString(), any()))
                .thenReturn(inserted);
        // Les conditions ont changé entre l'affichage (v1, côté app) et la réservation (v2
        // désormais en base, voir carte "Conditions de réservation gérées depuis le serveur").
        when(bookingTermService.getCurrentVersion()).thenReturn("v2");

        assertThatThrownBy(
                        () ->
                                bookingPaymentService()
                                        .createPaymentPlan(
                                                30L,
                                                null,
                                                PaymentPlan.FULL,
                                                new BigDecimal("90000"),
                                                pkg,
                                                USER_ID,
                                                "v1",
                                                List.of(1L),
                                                "ar"))
                .isInstanceOf(BookingTermException.TermsChangedException.class);
        verify(bookingPaymentRepository, never()).attachAcceptedTerms(anyLongV(), any(), any());
    }

    @Test
    void createPaymentPlan_withTerms_whenVersionNull_fallsBackToCurrentVersionAndActiveTerms() {
        // Compatibilité app antérieure à cette carte (voir critère d'acceptation "requête sans
        // version -> acceptée, enregistrée avec la version actuelle").
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(BigDecimal.ZERO);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("90000.00")), anyString()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE123", "txn-1", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(
                        anyLongV(), anyString(), anyString(), anyString(), any()))
                .thenReturn(inserted);
        when(bookingTermService.getCurrentVersion()).thenReturn("v2");
        when(bookingTermService.getActiveTerms()).thenReturn(List.of(term(1L, "شرط 1")));
        when(bookingPaymentRepository.attachAcceptedTerms(eq(10L), eq("v2"), any()))
                .thenReturn(inserted);

        bookingPaymentService()
                .createPaymentPlan(
                        30L,
                        null,
                        PaymentPlan.FULL,
                        new BigDecimal("90000"),
                        pkg,
                        USER_ID,
                        null,
                        null,
                        "ar");

        verify(bookingTermService, never()).findByIds(any());
        verify(bookingPaymentRepository).attachAcceptedTerms(eq(10L), eq("v2"), any());
    }

    @Test
    void toPurchasePayment_full_parsesAcceptedTermsSnapshot() {
        BookingPayment payment =
                new BookingPayment(
                        1L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.CONFIRMED,
                        new BigDecimal("90000"),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        "v1",
                        LocalDateTime.now(),
                        "[{\"id\":1,\"text\":\"شرط 1\"}]");

        UserPurchasePayment result = bookingPaymentService().toPurchasePayment(payment, List.of());

        assertThat(result.acceptedTermsVersion()).isEqualTo("v1");
        assertThat(result.acceptedTerms()).hasSize(1);
        assertThat(result.acceptedTerms().get(0).id()).isEqualTo(1L);
        assertThat(result.acceptedTerms().get(0).text()).isEqualTo("شرط 1");
    }

    @Test
    void toPurchasePayment_full_whenNoSnapshotYet_returnsEmptyAcceptedTerms() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);

        UserPurchasePayment result = bookingPaymentService().toPurchasePayment(payment, List.of());

        assertThat(result.acceptedTermsVersion()).isNull();
        assertThat(result.acceptedTerms()).isEmpty();
    }

    @Test
    void createPaymentPlan_full_withZeroDiscountSetting_chargesFullAmount() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(BigDecimal.ZERO);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("90000.00")), anyString()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE123", "txn-1", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(
                        anyLongV(), anyString(), anyString(), anyString(), any()))
                .thenReturn(inserted);

        bookingPaymentService()
                .createPaymentPlan(
                        30L, null, PaymentPlan.FULL, new BigDecimal("90000"), pkg, USER_ID);

        verify(bookingPaymentRepository)
                .insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"));
    }

    @Test
    void createGroupPaymentPlan_full_appliesDiscountAndLinksAllRooms() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        // Même réduction que createPaymentPlan (voir applyFullPaymentDiscount), appliquée au total
        // du groupe : 5% de 90000 -> 85500.00.
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(new BigDecimal("5"));
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        null,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("85500.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        null,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("85500.00")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("85500.00")), anyString()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE123", "txn-1", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(
                        anyLongV(), anyString(), anyString(), anyString(), any()))
                .thenReturn(inserted);

        BookingPayment result =
                bookingPaymentService()
                        .createGroupPaymentPlan(
                                List.of(31L, 32L),
                                PaymentPlan.FULL,
                                new BigDecimal("90000"),
                                pkg,
                                USER_ID);

        assertThat(result).isEqualTo(inserted);
        verify(bookingPaymentRepository).linkRoomsToGroupPayment(10L, List.of(31L, 32L));
    }

    @Test
    void createVipPaymentPlan_doesNotApplyFullPaymentDiscount() {
        // proposedPrice est un montant déjà négocié par l'admin, pas un tarif catalogue — la
        // réduction ne doit jamais s'y appliquer (voir applyFullPaymentDiscount).
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        null,
                        null,
                        5L,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("50000"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        null,
                        null,
                        5L,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("50000")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("50000")), anyString()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE123", "txn-1", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(
                        anyLongV(), anyString(), anyString(), anyString(), any()))
                .thenReturn(inserted);

        bookingPaymentService().createVipPaymentPlan(5L, new BigDecimal("50000"), USER_ID);

        verifyNoInteractions(appSettingService);
    }

    @Test
    void createOfferPaymentPlan_doesNotApplyFullPaymentDiscount() {
        // offerPrice est déjà le prix final de l'offre spéciale (voir RoomService.
        // reserveOfferBed), pas un tarif catalogue — la réduction ne doit jamais s'y appliquer
        // (voir applyFullPaymentDiscount), même raisonnement que createVipPaymentPlan.
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        null,
                        100L,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("45000"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        null,
                        100L,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("45000")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("45000")), anyString()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE123", "txn-1", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(
                        anyLongV(), anyString(), anyString(), anyString(), any()))
                .thenReturn(inserted);

        bookingPaymentService().createOfferPaymentPlan(100L, new BigDecimal("45000"), pkg, USER_ID);

        verifyNoInteractions(appSettingService);
    }

    @Test
    void createOfferPaymentPlan_appliesAgencyDiscount() {
        // Compte lié à un code agence (voir AgencyCodeService) : sa remise s'applique à tous ses
        // paiements, même au prix final d'une offre : 45000 - 5% = 42750.00.
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(agencyCodeRepository.findDiscountPercentageForAccount(USER_ID))
                .thenReturn(Optional.of(new BigDecimal("5")));
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        null,
                        100L,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("42750.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        null,
                        100L,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("42750.00")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("42750.00")), anyString()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE123", "txn-1", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(
                        anyLongV(), anyString(), anyString(), anyString(), any()))
                .thenReturn(inserted);

        bookingPaymentService().createOfferPaymentPlan(100L, new BigDecimal("45000"), pkg, USER_ID);

        verify(bookingPaymentRepository)
                .insert(
                        null,
                        100L,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("42750.00"));
    }

    @Test
    void createPaymentPlan_full_addsAgencyDiscountToFullPaymentDiscount() {
        // Les deux remises s'additionnent : 5% + 5% = 10% de 90000 = 81000.00 (et non 81225.00,
        // 5% puis 5% du reste).
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(new BigDecimal("5"));
        when(agencyCodeRepository.findDiscountPercentageForAccount(USER_ID))
                .thenReturn(Optional.of(new BigDecimal("5")));
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("81000.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("81000.00")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("81000.00")), anyString()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE123", "txn-1", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(
                        anyLongV(), anyString(), anyString(), anyString(), any()))
                .thenReturn(inserted);

        bookingPaymentService()
                .createPaymentPlan(
                        30L, null, PaymentPlan.FULL, new BigDecimal("90000"), pkg, USER_ID);

        verify(bookingPaymentRepository)
                .insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("81000.00"));
    }

    @Test
    void createPaymentPlan_installments_withoutPackageEndDate_throwsExceptionBeforeInserting() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);

        assertThatThrownBy(
                        () ->
                                bookingPaymentService()
                                        .createPaymentPlan(
                                                30L,
                                                null,
                                                PaymentPlan.INSTALLMENTS,
                                                new BigDecimal("90000"),
                                                pkg,
                                                USER_ID))
                .isInstanceOf(BookingPaymentException.PackageDatesMissingException.class);

        verify(bookingPaymentRepository, never()).insert(any(), any(), any(), any(), any(), any());
    }

    @Test
    void createPaymentPlan_installments_createsThreeTranchesWithDatesBasedOnEndDate() {
        LocalDate today = LocalDate.now();
        LocalDate endDate = today.plusDays(120);
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, endDate);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        null,
                        200L,
                        null,
                        PaymentPlan.INSTALLMENTS,
                        PaymentStatus.PENDING,
                        new BigDecimal("100000"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        null,
                        200L,
                        null,
                        PaymentPlan.INSTALLMENTS,
                        PaymentStatus.PENDING,
                        new BigDecimal("100000")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        // La passerelle ne doit recevoir que la 1ère tranche (60%), pas le total : le client paie
        // 60000 maintenant, pas les 100000 du montant complet.
        when(paymentGatewayClient.createPayment(
                        eq("+22890000000"), eq(new BigDecimal("60000.00")), any()))
                .thenReturn(
                        new PaymentGatewayResult(
                                "CODE456", "txn-2", LocalDateTime.now().plusMinutes(15)));
        when(bookingPaymentRepository.attachGatewayResult(eq(10L), any(), any(), any(), any()))
                .thenReturn(inserted);

        bookingPaymentService()
                .createPaymentPlan(
                        null,
                        200L,
                        PaymentPlan.INSTALLMENTS,
                        new BigDecimal("100000"),
                        pkg,
                        USER_ID);

        ArgumentCaptor<BigDecimal> amountCaptor = ArgumentCaptor.forClass(BigDecimal.class);
        ArgumentCaptor<LocalDate> dueDateCaptor = ArgumentCaptor.forClass(LocalDate.class);
        ArgumentCaptor<LocalDateTime> paidAtCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(bookingInstallmentRepository)
                .insert(
                        eq(10L),
                        eq(1),
                        amountCaptor.capture(),
                        dueDateCaptor.capture(),
                        paidAtCaptor.capture());
        verify(bookingInstallmentRepository)
                .insert(
                        eq(10L),
                        eq(2),
                        amountCaptor.capture(),
                        dueDateCaptor.capture(),
                        paidAtCaptor.capture());
        verify(bookingInstallmentRepository)
                .insert(
                        eq(10L),
                        eq(3),
                        amountCaptor.capture(),
                        dueDateCaptor.capture(),
                        paidAtCaptor.capture());

        List<BigDecimal> amounts = amountCaptor.getAllValues();
        assertThat(amounts.get(0)).isEqualByComparingTo("60000.00");
        assertThat(amounts.get(1)).isEqualByComparingTo("20000.00");
        assertThat(amounts.get(2)).isEqualByComparingTo("20000.00");
        // Le reliquat absorbe l'arrondi : la somme des 3 tranches doit exactement retomber sur le
        // total, quel que soit l'arrondi appliqué aux 2 premières.
        assertThat(amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("100000");

        // Tranche 2 : mi-chemin entre la date de réservation (aujourd'hui) et endDate. Tranche 3 :
        // endDate elle-même (la vraie échéance limite ; le rappel est envoyé quelques jours avant,
        // voir PaymentReminderService).
        long daysUntilEnd = ChronoUnit.DAYS.between(today, endDate);
        List<LocalDate> dueDates = dueDateCaptor.getAllValues();
        assertThat(dueDates.get(0)).isEqualTo(today);
        assertThat(dueDates.get(1)).isEqualTo(today.plusDays(daysUntilEnd / 2));
        assertThat(dueDates.get(2)).isEqualTo(endDate);

        // Les 3 tranches démarrent non payées : le paiement est PENDING tant qu'il n'est pas
        // confirmé par la passerelle de paiement.
        List<LocalDateTime> paidAts = paidAtCaptor.getAllValues();
        assertThat(paidAts.get(0)).isNull();
        assertThat(paidAts.get(1)).isNull();
        assertThat(paidAts.get(2)).isNull();
    }

    @Test
    void createVipPaymentPlan_insertsFullPaymentLinkedToVipRequestWithoutInstallments() {
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        null,
                        null,
                        5L,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("5000.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        null,
                        null,
                        5L,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("5000.00")))
                .thenReturn(inserted);
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(15);
        when(paymentGatewayClient.createPayment(
                        "+22890000000", new BigDecimal("5000.00"), "booking-payment-10"))
                .thenReturn(new PaymentGatewayResult("CODE789", "txn-vip-1", expiresAt));
        BookingPayment withGateway =
                new BookingPayment(
                        10L,
                        null,
                        null,
                        5L,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("5000.00"),
                        "CODE789",
                        "txn-vip-1",
                        "+22890000000",
                        expiresAt,
                        null);
        when(bookingPaymentRepository.attachGatewayResult(
                        10L, "CODE789", "txn-vip-1", "+22890000000", expiresAt))
                .thenReturn(withGateway);

        BookingPayment result =
                bookingPaymentService()
                        .createVipPaymentPlan(5L, new BigDecimal("5000.00"), USER_ID);

        assertThat(result).isEqualTo(withGateway);
        assertThat(result.vipRequestId()).isEqualTo(5L);
        verify(bookingInstallmentRepository, never())
                .insert(anyLongV(), anyIntV(), any(), any(), any());
    }

    private PaymentMethod moovMethod() {
        return new PaymentMethod(
                1L,
                "MOOV",
                "Moov Money",
                null,
                null,
                "12345678",
                "RAHA Voyages",
                "Payez avec le code dans la note",
                null,
                null,
                null,
                null,
                10,
                true,
                1,
                LocalDateTime.now(),
                LocalDateTime.now());
    }

    @Test
    void createPaymentPlan_full_withPaymentMethod_attachesManualPaymentWithoutGatewayCall() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(BigDecimal.ZERO);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00")))
                .thenReturn(inserted);
        when(paymentMethodService.getEnabledOrThrow("MOOV")).thenReturn(moovMethod());
        when(appSettingService.getIntValue(
                        BookingPaymentService.MANUAL_PAYMENT_EXPIRATION_MINUTES_KEY))
                .thenReturn(1440);
        when(paymentReferenceGenerator.generate()).thenReturn("OM23456");
        when(bookingPaymentRepository.existsByPaymentReference("OM23456")).thenReturn(false);
        when(bookingInstallmentRepository.existsByPaymentReference("OM23456")).thenReturn(false);
        BookingPayment withManualPayment =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        LocalDateTime.now().plusMinutes(1440),
                        null,
                        "MOOV",
                        "OM23456",
                        null);
        when(bookingPaymentRepository.attachManualPayment(
                        eq(10L), eq("MOOV"), eq("OM23456"), any()))
                .thenReturn(withManualPayment);

        BookingPayment result =
                bookingPaymentService()
                        .createPaymentPlan(
                                30L,
                                null,
                                PaymentPlan.FULL,
                                new BigDecimal("90000"),
                                pkg,
                                USER_ID,
                                "MOOV");

        assertThat(result).isEqualTo(withManualPayment);
        verifyNoInteractions(paymentGatewayClient);
        verify(bookingInstallmentRepository, never())
                .insert(anyLongV(), anyIntV(), any(), any(), any());
    }

    @Test
    void createPaymentPlan_withPaymentMethod_regeneratesReferenceOnCollision() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(BigDecimal.ZERO);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00")))
                .thenReturn(inserted);
        when(paymentMethodService.getEnabledOrThrow("MOOV")).thenReturn(moovMethod());
        when(appSettingService.getIntValue(
                        BookingPaymentService.MANUAL_PAYMENT_EXPIRATION_MINUTES_KEY))
                .thenReturn(1440);
        // 1er code déjà pris (collision) : doit régénérer plutôt que d'échouer ou d'insérer un
        // doublon (voir BookingPaymentService#generateUniquePaymentReference).
        when(paymentReferenceGenerator.generate()).thenReturn("OM00001", "OM00002");
        when(bookingPaymentRepository.existsByPaymentReference("OM00001")).thenReturn(true);
        when(bookingPaymentRepository.existsByPaymentReference("OM00002")).thenReturn(false);
        when(bookingInstallmentRepository.existsByPaymentReference("OM00002")).thenReturn(false);
        BookingPayment withManualPayment =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        LocalDateTime.now().plusMinutes(1440),
                        null,
                        "MOOV",
                        "OM00002",
                        null);
        when(bookingPaymentRepository.attachManualPayment(
                        eq(10L), eq("MOOV"), eq("OM00002"), any()))
                .thenReturn(withManualPayment);

        BookingPayment result =
                bookingPaymentService()
                        .createPaymentPlan(
                                30L,
                                null,
                                PaymentPlan.FULL,
                                new BigDecimal("90000"),
                                pkg,
                                USER_ID,
                                "MOOV");

        assertThat(result.paymentReference()).isEqualTo("OM00002");
        verify(paymentReferenceGenerator, times(2)).generate();
        verify(bookingPaymentRepository, never())
                .attachManualPayment(eq(10L), eq("MOOV"), eq("OM00001"), any());
    }

    @Test
    void createOfferRoomPaymentPlan_withBpay_expiresAfterTheOnlineDelayNotTheManualOne() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        BookingPayment inserted =
                new BookingPayment(
                        11L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("80000"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("80000")))
                .thenReturn(inserted);
        PaymentMethod moov = moovMethod();
        PaymentMethod bankily =
                new PaymentMethod(
                        2L,
                        "BANKILY",
                        "Bankily",
                        null,
                        null,
                        moov.merchantNumber(),
                        moov.merchantName(),
                        moov.instructionsFr(),
                        null,
                        null,
                        null,
                        null,
                        10,
                        true,
                        2,
                        LocalDateTime.now(),
                        LocalDateTime.now());
        when(paymentMethodService.getEnabledOrThrow("BANKILY")).thenReturn(bankily);
        when(appSettingService.getIntValue(
                        BookingPaymentService.ONLINE_PAYMENT_EXPIRATION_MINUTES_KEY))
                .thenReturn(15);
        when(paymentReferenceGenerator.generate()).thenReturn("OM00009");
        when(bookingPaymentRepository.existsByPaymentReference("OM00009")).thenReturn(false);
        when(bookingInstallmentRepository.existsByPaymentReference("OM00009")).thenReturn(false);
        when(bookingPaymentRepository.attachManualPayment(
                        eq(11L), eq("BANKILY"), eq("OM00009"), any()))
                .thenReturn(inserted);
        LocalDateTime before = LocalDateTime.now();

        bookingPaymentService()
                .createOfferRoomPaymentPlan(30L, new BigDecimal("80000"), pkg, USER_ID, "BANKILY");

        ArgumentCaptor<LocalDateTime> expiresAt = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(bookingPaymentRepository)
                .attachManualPayment(eq(11L), eq("BANKILY"), eq("OM00009"), expiresAt.capture());
        assertThat(expiresAt.getValue())
                .isBetween(before.plusMinutes(15), LocalDateTime.now().plusMinutes(15));
        verify(appSettingService, never())
                .getIntValue(BookingPaymentService.MANUAL_PAYMENT_EXPIRATION_MINUTES_KEY);
    }

    @Test
    void createPaymentPlan_withUnknownOrDisabledPaymentMethod_throwsExceptionWithoutGatewayCall() {
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, null);
        when(appSettingService.getDecimalValue(
                        BookingPaymentService.FULL_PAYMENT_DISCOUNT_PERCENTAGE_KEY))
                .thenReturn(BigDecimal.ZERO);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING,
                        new BigDecimal("90000.00")))
                .thenReturn(inserted);
        when(paymentMethodService.getEnabledOrThrow("INCONNU"))
                .thenThrow(
                        new PaymentMethodException.UnknownOrDisabledPaymentMethodException(
                                "Moyen de paiement inconnu ou désactivé"));

        assertThatThrownBy(
                        () ->
                                bookingPaymentService()
                                        .createPaymentPlan(
                                                30L,
                                                null,
                                                PaymentPlan.FULL,
                                                new BigDecimal("90000"),
                                                pkg,
                                                USER_ID,
                                                "INCONNU"))
                .isInstanceOf(PaymentMethodException.UnknownOrDisabledPaymentMethodException.class);
        verifyNoInteractions(paymentGatewayClient);
    }

    @Test
    void createPaymentPlan_installments_withPaymentMethod_createsTranches2And3WithOwnCodes() {
        LocalDate today = LocalDate.now();
        LocalDate endDate = today.plusDays(120);
        OmraPackage pkg = new OmraPackage(1L, "Omra Test", 10, null, endDate);
        BookingPayment inserted =
                new BookingPayment(
                        10L,
                        null,
                        200L,
                        null,
                        PaymentPlan.INSTALLMENTS,
                        PaymentStatus.PENDING,
                        new BigDecimal("100000"),
                        null,
                        null,
                        null,
                        null,
                        null);
        when(bookingPaymentRepository.insert(
                        null,
                        200L,
                        null,
                        PaymentPlan.INSTALLMENTS,
                        PaymentStatus.PENDING,
                        new BigDecimal("100000")))
                .thenReturn(inserted);
        when(paymentMethodService.getEnabledOrThrow("MOOV")).thenReturn(moovMethod());
        when(appSettingService.getIntValue(
                        BookingPaymentService.MANUAL_PAYMENT_EXPIRATION_MINUTES_KEY))
                .thenReturn(1440);
        // 1er/2e appel : codes des tranches 2 et 3 (voir createManualInstallments) ; 3e appel :
        // code
        // du paiement lui-même, qui représente la 1ère tranche (voir attachManualPayment).
        when(paymentReferenceGenerator.generate()).thenReturn("OM00001", "OM00002", "OM00003");
        when(bookingPaymentRepository.existsByPaymentReference(any())).thenReturn(false);
        when(bookingInstallmentRepository.existsByPaymentReference(any())).thenReturn(false);
        when(bookingPaymentRepository.attachManualPayment(
                        eq(10L), eq("MOOV"), eq("OM00003"), any()))
                .thenReturn(inserted);

        bookingPaymentService()
                .createPaymentPlan(
                        null,
                        200L,
                        PaymentPlan.INSTALLMENTS,
                        new BigDecimal("100000"),
                        pkg,
                        USER_ID,
                        "MOOV");

        // Tranche 1 : pas de code propre, représentée par booking_payment.paymentReference.
        verify(bookingInstallmentRepository)
                .insert(
                        eq(10L),
                        eq(1),
                        eq(new BigDecimal("60000.00")),
                        eq(today),
                        org.mockito.ArgumentMatchers.isNull());
        verify(bookingInstallmentRepository)
                .insertManual(
                        eq(10L),
                        eq(2),
                        eq(new BigDecimal("20000.00")),
                        any(),
                        eq("MOOV"),
                        eq("OM00001"));
        verify(bookingInstallmentRepository)
                .insertManual(
                        eq(10L),
                        eq(3),
                        eq(new BigDecimal("20000.00")),
                        any(),
                        eq("MOOV"),
                        eq("OM00002"));
        verifyNoInteractions(paymentGatewayClient);
    }

    @Test
    void declare_whenPaymentDoesNotExist_throwsException() {
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().declare(USER_ID, 10L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
        verify(bookingPaymentRepository, never()).declare(anyLongV());
    }

    @Test
    void declare_whenPaymentBelongsToAnotherUser_throwsException() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(
                        List.of(
                                new Room(
                                        30L, 2, 1L, 2, 2, UUID.randomUUID(), LocalDateTime.now())));

        assertThatThrownBy(() -> bookingPaymentService().declare(USER_ID, 10L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
        verify(bookingPaymentRepository, never()).declare(anyLongV());
    }

    @Test
    void declare_whenNotPendingManualPayment_throwsException() {
        // Ex. flux passerelle Moov (pas de payment_reference) ou déjà déclaré/confirmé/expiré :
        // la clause SQL ne matche aucune ligne (voir BookingPaymentTable.DECLARE_PAYMENT).
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));
        when(bookingPaymentRepository.declare(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().declare(USER_ID, 10L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
    }

    @Test
    void declare_whenPendingManualPayment_declaresAndReturnsUpdatedPayment() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));
        BookingPayment declared = withStatus(payment, PaymentStatus.PENDING_VERIFICATION);
        when(bookingPaymentRepository.declare(10L)).thenReturn(Optional.of(declared));

        BookingPayment result = bookingPaymentService().declare(USER_ID, 10L);

        assertThat(result.status()).isEqualTo(PaymentStatus.PENDING_VERIFICATION);
    }

    @Test
    void declareInstallment_whenInstallmentDoesNotExist_throwsException() {
        when(bookingInstallmentRepository.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().declareInstallment(USER_ID, 10L, 1L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
    }

    @Test
    void declareInstallment_whenInstallmentBelongsToDifferentPayment_throwsException() {
        BookingInstallment installment =
                new BookingInstallment(
                        1L,
                        99L,
                        2,
                        new BigDecimal("20000"),
                        LocalDate.now(),
                        null,
                        null,
                        null,
                        false,
                        "MOOV",
                        "OM00001",
                        null);
        when(bookingInstallmentRepository.findById(1L)).thenReturn(Optional.of(installment));

        assertThatThrownBy(() -> bookingPaymentService().declareInstallment(USER_ID, 10L, 1L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
        verify(bookingPaymentRepository, never()).findById(anyLongV());
    }

    @Test
    void declareInstallment_whenBelongsToAnotherUser_throwsException() {
        BookingInstallment installment =
                new BookingInstallment(
                        1L,
                        10L,
                        2,
                        new BigDecimal("20000"),
                        LocalDate.now(),
                        null,
                        null,
                        null,
                        false,
                        "MOOV",
                        "OM00001",
                        null);
        when(bookingInstallmentRepository.findById(1L)).thenReturn(Optional.of(installment));
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.INSTALLMENTS);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(
                        List.of(
                                new Room(
                                        30L, 2, 1L, 2, 2, UUID.randomUUID(), LocalDateTime.now())));

        assertThatThrownBy(() -> bookingPaymentService().declareInstallment(USER_ID, 10L, 1L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
        verify(bookingInstallmentRepository, never()).declare(anyLongV());
    }

    @Test
    void declareInstallment_whenPending_declaresAndReturnsUpdatedInstallment() {
        BookingInstallment installment =
                new BookingInstallment(
                        1L,
                        10L,
                        2,
                        new BigDecimal("20000"),
                        LocalDate.now(),
                        null,
                        null,
                        null,
                        false,
                        "MOOV",
                        "OM00001",
                        null);
        when(bookingInstallmentRepository.findById(1L)).thenReturn(Optional.of(installment));
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.INSTALLMENTS);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));
        BookingInstallment declared =
                new BookingInstallment(
                        1L,
                        10L,
                        2,
                        new BigDecimal("20000"),
                        LocalDate.now(),
                        null,
                        null,
                        null,
                        false,
                        "MOOV",
                        "OM00001",
                        LocalDateTime.now());
        when(bookingInstallmentRepository.declare(1L)).thenReturn(Optional.of(declared));

        BookingInstallment result = bookingPaymentService().declareInstallment(USER_ID, 10L, 1L);

        assertThat(result.declaredAt()).isNotNull();
    }

    @Test
    void markInstallmentPaidManually_whenNotFound_throwsException() {
        when(bookingInstallmentRepository.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().markInstallmentPaidManually(1L, ADMIN_ID))
                .isInstanceOf(BookingPaymentException.InstallmentNotFoundException.class);
    }

    @Test
    void markInstallmentPaidManually_whenAlreadyPaid_throwsException() {
        BookingInstallment paid =
                new BookingInstallment(
                        1L,
                        10L,
                        2,
                        new BigDecimal("20000"),
                        LocalDate.now(),
                        LocalDateTime.now(),
                        null,
                        null,
                        false);
        when(bookingInstallmentRepository.findById(1L)).thenReturn(Optional.of(paid));

        assertThatThrownBy(() -> bookingPaymentService().markInstallmentPaidManually(1L, ADMIN_ID))
                .isInstanceOf(BookingPaymentException.InstallmentAlreadyPaidException.class);

        verify(bookingInstallmentRepository, never()).markPaidManually(1L, ADMIN_ID);
    }

    @Test
    void markInstallmentPaidManually_whenUnpaid_marksItPaidWithAdminAudit() {
        BookingInstallment unpaid =
                new BookingInstallment(
                        1L,
                        10L,
                        2,
                        new BigDecimal("20000"),
                        LocalDate.now(),
                        null,
                        null,
                        null,
                        false);
        BookingInstallment updated =
                new BookingInstallment(
                        1L,
                        10L,
                        2,
                        new BigDecimal("20000"),
                        LocalDate.now(),
                        LocalDateTime.now(),
                        null,
                        ADMIN_ID,
                        true);
        when(bookingInstallmentRepository.findById(1L)).thenReturn(Optional.of(unpaid));
        when(bookingInstallmentRepository.markPaidManually(1L, ADMIN_ID))
                .thenReturn(Optional.of(updated));

        BookingInstallment result =
                bookingPaymentService().markInstallmentPaidManually(1L, ADMIN_ID);

        assertThat(result.paidAt()).isNotNull();
        assertThat(result.paidByAdminId()).isEqualTo(ADMIN_ID);
        assertThat(result.paidManually()).isTrue();
        // Peut amener l'achat à intégralement payé (voir InvoiceService.generateIfFullyPaid, qui
        // vérifie lui-même que les 3 tranches le sont).
        verify(invoiceService).generateIfFullyPaid(10L);
    }

    @Test
    void markInstallmentPaidManually_whenOwnerResolvable_notifiesOwner() {
        BookingInstallment unpaid =
                new BookingInstallment(
                        1L,
                        10L,
                        2,
                        new BigDecimal("20000"),
                        LocalDate.now(),
                        null,
                        null,
                        null,
                        false);
        BookingInstallment updated =
                new BookingInstallment(
                        1L,
                        10L,
                        2,
                        new BigDecimal("20000"),
                        LocalDate.now(),
                        LocalDateTime.now(),
                        null,
                        ADMIN_ID,
                        true);
        when(bookingInstallmentRepository.findById(1L)).thenReturn(Optional.of(unpaid));
        when(bookingInstallmentRepository.markPaidManually(1L, ADMIN_ID))
                .thenReturn(Optional.of(updated));
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.INSTALLMENTS);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));

        bookingPaymentService().markInstallmentPaidManually(1L, ADMIN_ID);

        verify(notificationService).create(eq(USER_ID), eq("Paiement confirmé"), anyString());
    }

    @Test
    void confirmManually_whenPaymentDoesNotExist_throwsException() {
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().confirmManually(10L, ADMIN_ID))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
        verify(bookingPaymentRepository, never()).confirmManually(anyLongV(), any());
    }

    @Test
    void confirmManually_whenAlreadyConfirmedOrExpired_throwsConflict() {
        BookingPayment payment =
                withStatus(pendingPayment(30L, null, PaymentPlan.FULL), PaymentStatus.CONFIRMED);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.confirmManually(10L, ADMIN_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().confirmManually(10L, ADMIN_ID))
                .isInstanceOf(BookingPaymentException.PaymentNotConfirmableException.class);
        verify(invoiceService, never()).generateIfFullyPaid(anyLongV());
    }

    @Test
    void confirmManually_full_confirmsNotifiesAndGeneratesInvoice() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        BookingPayment confirmed = withStatus(payment, PaymentStatus.CONFIRMED);
        // 1er appel (getPaymentOrThrow) : paiement encore PENDING. 2e appel (relecture après
        // invoiceService.generateIfFullyPaid, voir confirmManually) : reflète l'état confirmé,
        // potentiellement enrichi de la facture juste générée.
        when(bookingPaymentRepository.findById(10L))
                .thenReturn(Optional.of(payment))
                .thenReturn(Optional.of(confirmed));
        when(bookingPaymentRepository.confirmManually(10L, ADMIN_ID))
                .thenReturn(Optional.of(confirmed));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));

        BookingPayment result = bookingPaymentService().confirmManually(10L, ADMIN_ID);

        assertThat(result.status()).isEqualTo(PaymentStatus.CONFIRMED);
        verify(notificationService).create(eq(USER_ID), eq("Paiement confirmé"), anyString());
        verify(invoiceService).generateIfFullyPaid(10L);
        // Pas déclenché pour un plan FULL (aucune tranche à marquer payée).
        verify(bookingInstallmentRepository, never())
                .findByPaymentIdAndSequence(anyLongV(), anyIntV());
    }

    @Test
    void confirmManually_installments_marksFirstInstallmentPaidEvenWithoutUserDeclaration() {
        // Possible même si l'utilisateur n'a pas appuyé sur « J'ai payé » (voir carte "Backend pour
        // le panel admin") : le paiement reste PENDING (jamais déclaré) quand l'admin confirme.
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.INSTALLMENTS);
        BookingPayment confirmed = withStatus(payment, PaymentStatus.CONFIRMED);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.confirmManually(10L, ADMIN_ID))
                .thenReturn(Optional.of(confirmed));
        when(bookingInstallmentRepository.findByPaymentIdAndSequence(10L, 1))
                .thenReturn(
                        Optional.of(
                                new BookingInstallment(
                                        1L,
                                        10L,
                                        1,
                                        new BigDecimal("54000"),
                                        LocalDate.now(),
                                        null,
                                        null,
                                        null,
                                        false)));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));

        bookingPaymentService().confirmManually(10L, ADMIN_ID);

        verify(bookingInstallmentRepository).markPaid(1L);
    }

    @Test
    void rejectManually_whenPaymentDoesNotExist_throwsException() {
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().rejectManually(10L, "Montant incorrect"))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
    }

    @Test
    void rejectManually_whenAlreadyConfirmedOrExpired_throwsConflict() {
        BookingPayment payment =
                withStatus(pendingPayment(30L, null, PaymentPlan.FULL), PaymentStatus.EXPIRED);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.rejectManually(10L, "Expiré")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().rejectManually(10L, "Expiré"))
                .isInstanceOf(BookingPaymentException.PaymentNotConfirmableException.class);
    }

    @Test
    void rejectManually_whenPending_notifiesOwnerWithReasonAndReturnsToPending() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        BookingPayment rejected = withStatus(payment, PaymentStatus.PENDING);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.rejectManually(10L, "Aucun transfert trouvé"))
                .thenReturn(Optional.of(rejected));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));

        BookingPayment result =
                bookingPaymentService().rejectManually(10L, "Aucun transfert trouvé");

        assertThat(result.status()).isEqualTo(PaymentStatus.PENDING);
        verify(notificationService)
                .create(
                        eq(USER_ID),
                        eq("Paiement rejeté"),
                        org.mockito.ArgumentMatchers.contains("Aucun transfert trouvé"));
    }

    @Test
    void listPaymentsForAdmin_normalizesReferenceAndMergesPaymentsAndInstallments() {
        BookingPayment payment =
                new BookingPayment(
                        10L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.PENDING_VERIFICATION,
                        new BigDecimal("90000"),
                        null,
                        null,
                        null,
                        LocalDateTime.now(),
                        LocalDateTime.now().minusHours(2),
                        "MOOV",
                        "OM7K3P9",
                        LocalDateTime.now().minusHours(1));
        when(bookingPaymentRepository.findForAdminVerification(
                        eq(PaymentStatus.PENDING_VERIFICATION),
                        isNull(),
                        eq("OM7K3P9"),
                        isNull(),
                        isNull()))
                .thenReturn(List.of(payment));
        when(bookingInstallmentRepository.findForAdminVerification(
                        eq(true), isNull(), eq("OM7K3P9"), isNull(), isNull()))
                .thenReturn(List.of());
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(user("+22890000000")));

        List<AdminPaymentVerificationItem> result =
                bookingPaymentService()
                        .listPaymentsForAdmin(
                                PaymentStatus.PENDING_VERIFICATION, null, "om 7k3p9", null, null);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).id()).isEqualTo("payment-10");
        assertThat(result.get(0).paymentReference()).isEqualTo("OM7K3P9");
        assertThat(result.get(0).userPhone()).isEqualTo("+22890000000");
    }

    @Test
    void listPaymentsForAdmin_whenStatusIsConfirmed_skipsInstallmentQueryEntirely() {
        when(bookingPaymentRepository.findForAdminVerification(
                        eq(PaymentStatus.CONFIRMED), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(List.of());

        bookingPaymentService()
                .listPaymentsForAdmin(PaymentStatus.CONFIRMED, null, null, null, null);

        verify(bookingInstallmentRepository, never())
                .findForAdminVerification(any(), any(), any(), any(), any());
    }

    private BookingPayment paymentWithInvoice(String invoiceKey, String invoiceNumber) {
        return new BookingPayment(
                10L,
                30L,
                null,
                null,
                PaymentPlan.FULL,
                PaymentStatus.CONFIRMED,
                new BigDecimal("90000"),
                null,
                null,
                null,
                null,
                LocalDateTime.now(),
                null,
                null,
                null,
                null,
                null,
                null,
                invoiceKey,
                invoiceNumber,
                invoiceKey == null ? null : LocalDateTime.now());
    }

    @Test
    void getInvoiceForAdmin_whenPaymentNotFound_throwsException() {
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().getInvoiceForAdmin(10L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
    }

    @Test
    void getInvoiceForAdmin_whenNoInvoiceYet_throwsException() {
        when(bookingPaymentRepository.findById(10L))
                .thenReturn(Optional.of(paymentWithInvoice(null, null)));

        assertThatThrownBy(() -> bookingPaymentService().getInvoiceForAdmin(10L))
                .isInstanceOf(BookingPaymentException.InvoiceNotAvailableException.class);
        verifyNoInteractions(fileStorageService);
    }

    @Test
    void getInvoiceForAdmin_whenInvoiceExists_returnsPresignedUrlWithoutOwnershipCheck() {
        // Contrairement à getInvoiceDownloadUrl (route client) : pas de vérification de
        // propriétaire, donc pas besoin de stuber roomRepository/resolveOwnerUserId ici.
        BookingPayment payment =
                paymentWithInvoice("invoices/OMR-2026-000042.pdf", "OMR-2026-000042");
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(fileStorageService.generatePresignedUrl("invoices/OMR-2026-000042.pdf"))
                .thenReturn("https://storage.example.com/signed-url");

        AdminInvoiceResponse result = bookingPaymentService().getInvoiceForAdmin(10L);

        assertThat(result.invoiceNumber()).isEqualTo("OMR-2026-000042");
        assertThat(result.downloadUrl()).isEqualTo("https://storage.example.com/signed-url");
    }

    @Test
    void regenerateInvoiceForAdmin_delegatesToInvoiceServiceAndReturnsPresignedUrl() {
        BookingPayment regenerated = paymentWithInvoice("invoices/new-key.pdf", "OMR-2026-000042");
        when(invoiceService.regenerateInvoice(10L)).thenReturn(regenerated);
        when(fileStorageService.generatePresignedUrl("invoices/new-key.pdf"))
                .thenReturn("https://storage.example.com/signed-url-2");

        AdminInvoiceResponse result = bookingPaymentService().regenerateInvoiceForAdmin(10L);

        assertThat(result.invoiceNumber()).isEqualTo("OMR-2026-000042");
        assertThat(result.downloadUrl()).isEqualTo("https://storage.example.com/signed-url-2");
    }

    @Test
    void toPurchasePayment_full_whenInvoiceGenerated_exposesInvoiceInfo() {
        BookingPayment payment =
                paymentWithInvoice("invoices/OMR-2026-000042.pdf", "OMR-2026-000042");

        UserPurchasePayment result = bookingPaymentService().toPurchasePayment(payment, List.of());

        assertThat(result.hasInvoice()).isTrue();
        assertThat(result.invoiceNumber()).isEqualTo("OMR-2026-000042");
        assertThat(result.invoiceGeneratedAt()).isNotNull();
    }

    @Test
    void toPurchasePayment_full_whenNoInvoiceYet_hasInvoiceIsFalse() {
        BookingPayment payment = paymentWithInvoice(null, null);

        UserPurchasePayment result = bookingPaymentService().toPurchasePayment(payment, List.of());

        assertThat(result.hasInvoice()).isFalse();
        assertThat(result.invoiceNumber()).isNull();
    }

    @Test
    void toPurchasePayment_full_isFullyPaidWithNoInstallments() {
        BookingPayment payment =
                new BookingPayment(
                        1L,
                        30L,
                        null,
                        null,
                        PaymentPlan.FULL,
                        PaymentStatus.CONFIRMED,
                        new BigDecimal("90000"),
                        null,
                        null,
                        null,
                        null,
                        null);

        UserPurchasePayment result = bookingPaymentService().toPurchasePayment(payment, List.of());

        assertThat(result.id()).isEqualTo(1L);
        assertThat(result.plan()).isEqualTo(PaymentPlan.FULL);
        assertThat(result.paidAmount()).isEqualByComparingTo("90000");
        assertThat(result.remainingAmount()).isEqualByComparingTo("0");
        assertThat(result.nextDueDate()).isNull();
        assertThat(result.installments()).isEmpty();
    }

    @Test
    void toPurchasePayment_installments_computesPaidRemainingAndNextDueDate() {
        BookingPayment payment =
                new BookingPayment(
                        1L,
                        null,
                        200L,
                        null,
                        PaymentPlan.INSTALLMENTS,
                        PaymentStatus.CONFIRMED,
                        new BigDecimal("100000"),
                        null,
                        null,
                        null,
                        null,
                        null);
        LocalDate secondDueDate = LocalDate.of(2026, 4, 1);
        LocalDate thirdDueDate = LocalDate.of(2026, 5, 1);
        List<BookingInstallment> installments =
                List.of(
                        new BookingInstallment(
                                1L,
                                1L,
                                1,
                                new BigDecimal("60000"),
                                LocalDate.now(),
                                LocalDateTime.now(),
                                null,
                                null,
                                false),
                        new BookingInstallment(
                                2L,
                                1L,
                                2,
                                new BigDecimal("20000"),
                                secondDueDate,
                                null,
                                null,
                                null,
                                false),
                        new BookingInstallment(
                                3L,
                                1L,
                                3,
                                new BigDecimal("20000"),
                                thirdDueDate,
                                null,
                                null,
                                null,
                                false));

        UserPurchasePayment result =
                bookingPaymentService().toPurchasePayment(payment, installments);

        assertThat(result.id()).isEqualTo(1L);
        assertThat(result.plan()).isEqualTo(PaymentPlan.INSTALLMENTS);
        assertThat(result.paidAmount()).isEqualByComparingTo("60000");
        assertThat(result.remainingAmount()).isEqualByComparingTo("40000");
        assertThat(result.nextDueDate()).isEqualTo(secondDueDate);
        assertThat(result.installments()).hasSize(3);
    }

    private BookingPayment pendingPayment(Long roomId, Long bedId, PaymentPlan plan) {
        return pendingPayment(roomId, bedId, null, plan);
    }

    private BookingPayment vipPendingPayment(long vipRequestId, PaymentPlan plan) {
        return pendingPayment(null, null, vipRequestId, plan);
    }

    /** roomId/bedId/vipRequestId tous null : paiement groupé (voir migration V43). */
    private BookingPayment groupPendingPayment(PaymentPlan plan) {
        return pendingPayment(null, null, null, plan);
    }

    private VipRequest vipRequest(long id) {
        return new VipRequest(
                id,
                USER_ID,
                1L,
                1L,
                LocalDate.now().plusDays(10),
                LocalDate.now().plusDays(15),
                2L,
                LocalDate.now().plusDays(15),
                LocalDate.now().plusDays(20),
                4,
                "Royal Air Maroc",
                VipRequestStatus.ACCEPTED,
                new BigDecimal("5000.00"),
                null,
                LocalDateTime.now());
    }

    private BookingPayment pendingPayment(
            Long roomId, Long bedId, Long vipRequestId, PaymentPlan plan) {
        return new BookingPayment(
                10L,
                roomId,
                bedId,
                vipRequestId,
                plan,
                PaymentStatus.PENDING,
                new BigDecimal("90000"),
                "CODE123",
                "txn-1",
                "+22890000000",
                LocalDateTime.now().plusMinutes(15),
                LocalDateTime.now());
    }

    private BookingPayment withStatus(BookingPayment payment, PaymentStatus status) {
        return new BookingPayment(
                payment.id(),
                payment.roomId(),
                payment.bedId(),
                payment.vipRequestId(),
                payment.plan(),
                status,
                payment.totalAmount(),
                payment.moovPaymentCode(),
                payment.moovTransactionId(),
                payment.payerPhone(),
                payment.expiresAt(),
                payment.createdAt());
    }

    @Test
    void confirmFromGateway_whenTransactionIdUnknown_throwsException() {
        when(bookingPaymentRepository.findByMoovTransactionId("inconnu"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().confirmFromGateway("inconnu", "SUCCESS"))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);

        verify(bookingPaymentRepository, never()).updateStatusIfPending(anyLongV(), any());
        verifyNoInteractions(notificationService);
    }

    @Test
    void confirmFromGateway_whenSuccessAndFullPlan_confirmsAndNotifiesOwner() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        when(bookingPaymentRepository.findByMoovTransactionId("txn-1"))
                .thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.updateStatusIfPending(10L, PaymentStatus.CONFIRMED))
                .thenReturn(Optional.of(withStatus(payment, PaymentStatus.CONFIRMED)));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));

        bookingPaymentService().confirmFromGateway("txn-1", "SUCCESS");

        verify(bookingPaymentRepository).updateStatusIfPending(10L, PaymentStatus.CONFIRMED);
        // Plan FULL : aucune tranche à marquer payée.
        verify(bookingInstallmentRepository, never())
                .findByPaymentIdAndSequence(anyLongV(), anyIntV());
        verify(notificationService).create(eq(USER_ID), eq("Paiement confirmé"), anyString());
        // Plan FULL : intégralement payé dès cette confirmation (voir InvoiceService).
        verify(invoiceService).generateIfFullyPaid(10L);
    }

    @Test
    void confirmFromGateway_whenSuccessAndInstallments_marksFirstInstallmentPaid() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.INSTALLMENTS);
        when(bookingPaymentRepository.findByMoovTransactionId("txn-1"))
                .thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.updateStatusIfPending(10L, PaymentStatus.CONFIRMED))
                .thenReturn(Optional.of(withStatus(payment, PaymentStatus.CONFIRMED)));
        when(bookingInstallmentRepository.findByPaymentIdAndSequence(10L, 1))
                .thenReturn(
                        Optional.of(
                                new BookingInstallment(
                                        1L,
                                        10L,
                                        1,
                                        new BigDecimal("54000"),
                                        LocalDate.now(),
                                        null,
                                        null,
                                        null,
                                        false)));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));

        bookingPaymentService().confirmFromGateway("txn-1", "success");

        // Seule la 1ère tranche est réglée à la confirmation : les 2 autres restent dues.
        verify(bookingInstallmentRepository).markPaid(1L);
        verify(notificationService).create(eq(USER_ID), eq("Paiement confirmé"), anyString());
    }

    @Test
    void confirmFromGateway_whenStatusIsNotASuccess_marksFailedAndLeavesInstallmentsUnpaid() {
        BookingPayment payment = pendingPayment(null, 200L, PaymentPlan.INSTALLMENTS);
        when(bookingPaymentRepository.findByMoovTransactionId("txn-1"))
                .thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.updateStatusIfPending(10L, PaymentStatus.FAILED))
                .thenReturn(Optional.of(withStatus(payment, PaymentStatus.FAILED)));
        when(bedRepository.findByIds(List.of(200L)))
                .thenReturn(List.of(new Bed(200L, 1, true, 30L, USER_ID, LocalDateTime.now())));

        // Statut inconnu de la doc Moov : traité comme un échec, jamais comme une confirmation.
        bookingPaymentService().confirmFromGateway("txn-1", "REJECTED");

        verify(bookingPaymentRepository).updateStatusIfPending(10L, PaymentStatus.FAILED);
        verify(bookingInstallmentRepository, never()).markPaid(anyLongV());
        verify(notificationService).create(eq(USER_ID), eq("Paiement échoué"), anyString());
        verify(invoiceService, never()).generateIfFullyPaid(anyLongV());
    }

    @Test
    void confirmFromGateway_forBedBooking_notifiesTheBedOwner() {
        BookingPayment payment = pendingPayment(null, 200L, PaymentPlan.FULL);
        when(bookingPaymentRepository.findByMoovTransactionId("txn-1"))
                .thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.updateStatusIfPending(10L, PaymentStatus.CONFIRMED))
                .thenReturn(Optional.of(withStatus(payment, PaymentStatus.CONFIRMED)));
        when(bedRepository.findByIds(List.of(200L)))
                .thenReturn(List.of(new Bed(200L, 1, true, 30L, USER_ID, LocalDateTime.now())));

        bookingPaymentService().confirmFromGateway("txn-1", "CONFIRMED");

        verify(notificationService).create(eq(USER_ID), eq("Paiement confirmé"), anyString());
    }

    @Test
    void confirmFromGateway_forVipRequestBooking_notifiesTheVipRequestOwner() {
        BookingPayment payment = vipPendingPayment(5L, PaymentPlan.FULL);
        when(bookingPaymentRepository.findByMoovTransactionId("txn-1"))
                .thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.updateStatusIfPending(10L, PaymentStatus.CONFIRMED))
                .thenReturn(Optional.of(withStatus(payment, PaymentStatus.CONFIRMED)));
        when(vipRequestRepository.findByIds(List.of(5L))).thenReturn(List.of(vipRequest(5L)));

        bookingPaymentService().confirmFromGateway("txn-1", "CONFIRMED");

        verify(notificationService).create(eq(USER_ID), eq("Paiement confirmé"), anyString());
    }

    @Test
    void confirmFromGateway_whenPaymentNoLongerPending_doesNothing() {
        BookingPayment alreadyConfirmed =
                withStatus(
                        pendingPayment(30L, null, PaymentPlan.INSTALLMENTS),
                        PaymentStatus.CONFIRMED);
        when(bookingPaymentRepository.findByMoovTransactionId("txn-1"))
                .thenReturn(Optional.of(alreadyConfirmed));
        // La clause SQL status = 'PENDING' n'a mis à jour aucune ligne : webhook rejoué par Moov.
        when(bookingPaymentRepository.updateStatusIfPending(10L, PaymentStatus.CONFIRMED))
                .thenReturn(Optional.empty());

        bookingPaymentService().confirmFromGateway("txn-1", "SUCCESS");

        verify(bookingInstallmentRepository, never()).markPaid(anyLongV());
        verifyNoInteractions(notificationService);
    }

    @Test
    void confirmFromGateway_calledTwiceForSameTransactionId_confirmsOnlyOnce() {
        // Tâche 9 : le webhook Moov peut rejouer le même événement, et le job de vérification de
        // secours (PendingPaymentCheckService) peut se déclencher en parallèle sur le même
        // transactionId. Les deux passent par confirmFromGateway ; seul le 1er appel doit
        // effectivement confirmer, marquer la tranche et notifier.
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.INSTALLMENTS);
        when(bookingPaymentRepository.findByMoovTransactionId("txn-1"))
                .thenReturn(Optional.of(payment));
        // 1er appel : la clause SQL status = 'PENDING' matche, la ligne est mise à jour. 2e appel :
        // le paiement n'est plus PENDING, 0 ligne affectée -> Optional.empty (voir
        // BookingPaymentRepository.updateStatusIfPending).
        when(bookingPaymentRepository.updateStatusIfPending(10L, PaymentStatus.CONFIRMED))
                .thenReturn(Optional.of(withStatus(payment, PaymentStatus.CONFIRMED)))
                .thenReturn(Optional.empty());
        when(bookingInstallmentRepository.findByPaymentIdAndSequence(10L, 1))
                .thenReturn(
                        Optional.of(
                                new BookingInstallment(
                                        1L,
                                        10L,
                                        1,
                                        new BigDecimal("54000"),
                                        LocalDate.now(),
                                        null,
                                        null,
                                        null,
                                        false)));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));
        BookingPaymentService service = bookingPaymentService();

        service.confirmFromGateway("txn-1", "SUCCESS");
        service.confirmFromGateway("txn-1", "SUCCESS");

        verify(bookingPaymentRepository, times(2))
                .updateStatusIfPending(10L, PaymentStatus.CONFIRMED);
        verify(bookingInstallmentRepository, times(1)).markPaid(1L);
        verify(notificationService, times(1))
                .create(eq(USER_ID), eq("Paiement confirmé"), anyString());
    }

    @Test
    void getStatusForUser_whenPaymentDoesNotExist_throwsException() {
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().getStatusForUser(USER_ID, 10L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
    }

    @Test
    void getStatusForUser_whenPaymentBelongsToAnotherUser_throwsException() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(
                        List.of(
                                new Room(
                                        30L, 2, 1L, 2, 2, UUID.randomUUID(), LocalDateTime.now())));

        assertThatThrownBy(() -> bookingPaymentService().getStatusForUser(USER_ID, 10L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
    }

    @Test
    void getStatusForUser_whenOwnedRoomPayment_returnsStatus() {
        BookingPayment payment =
                withStatus(
                        pendingPayment(30L, null, PaymentPlan.INSTALLMENTS),
                        PaymentStatus.CONFIRMED);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));

        PaymentStatusResponse result = bookingPaymentService().getStatusForUser(USER_ID, 10L);

        assertThat(result.id()).isEqualTo(10L);
        assertThat(result.status()).isEqualTo(PaymentStatus.CONFIRMED);
        assertThat(result.paymentCode()).isEqualTo(payment.moovPaymentCode());
        assertThat(result.expiresAt()).isEqualTo(payment.expiresAt());
    }

    @Test
    void getStatusForUser_whenPaymentExpired_returnsExpiredStatus() {
        BookingPayment payment =
                withStatus(pendingPayment(30L, null, PaymentPlan.FULL), PaymentStatus.EXPIRED);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));

        PaymentStatusResponse result = bookingPaymentService().getStatusForUser(USER_ID, 10L);

        assertThat(result.status()).isEqualTo(PaymentStatus.EXPIRED);
    }

    @Test
    void getStatusForUser_whenOwnedBedPayment_returnsStatus() {
        BookingPayment payment = pendingPayment(null, 200L, PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(bedRepository.findByIds(List.of(200L)))
                .thenReturn(List.of(new Bed(200L, 1, true, 30L, USER_ID, LocalDateTime.now())));

        PaymentStatusResponse result = bookingPaymentService().getStatusForUser(USER_ID, 10L);

        assertThat(result.status()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    void getStatusForUser_whenOwnedVipRequestPayment_returnsStatus() {
        BookingPayment payment = vipPendingPayment(5L, PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(vipRequestRepository.findByIds(List.of(5L))).thenReturn(List.of(vipRequest(5L)));

        PaymentStatusResponse result = bookingPaymentService().getStatusForUser(USER_ID, 10L);

        assertThat(result.status()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    void getStatusForUser_whenOwnedGroupPayment_returnsStatus() {
        BookingPayment payment = groupPendingPayment(PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.findGroupRoomIds(10L)).thenReturn(List.of(31L, 32L));
        when(roomRepository.findByIds(List.of(31L, 32L)))
                .thenReturn(
                        List.of(
                                new Room(31L, 3, 1L, 3, 3, USER_ID, LocalDateTime.now()),
                                new Room(32L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));

        PaymentStatusResponse result = bookingPaymentService().getStatusForUser(USER_ID, 10L);

        assertThat(result.status()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    void getStatusForUser_whenGroupPaymentBelongsToAnotherUser_throwsException() {
        BookingPayment payment = groupPendingPayment(PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(bookingPaymentRepository.findGroupRoomIds(10L)).thenReturn(List.of(31L));
        when(roomRepository.findByIds(List.of(31L)))
                .thenReturn(
                        List.of(
                                new Room(
                                        31L, 3, 1L, 3, 3, UUID.randomUUID(), LocalDateTime.now())));

        assertThatThrownBy(() -> bookingPaymentService().getStatusForUser(USER_ID, 10L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
    }

    @Test
    void findPaymentsByRoomIds_mergesDirectAndGroupPayments() {
        BookingPayment directPayment = pendingPayment(30L, null, PaymentPlan.FULL);
        BookingPayment groupPayment = groupPendingPayment(PaymentPlan.FULL);
        when(bookingPaymentRepository.findByRoomIds(List.of(30L, 31L)))
                .thenReturn(List.of(directPayment));
        when(bookingPaymentRepository.findGroupPaymentsByRoomIds(List.of(30L, 31L)))
                .thenReturn(Map.of(31L, groupPayment));

        Map<Long, BookingPayment> result =
                bookingPaymentService().findPaymentsByRoomIds(List.of(30L, 31L));

        assertThat(result).containsEntry(30L, directPayment).containsEntry(31L, groupPayment);
    }

    @Test
    void getInvoiceDownloadUrl_whenPaymentDoesNotExist_throwsException() {
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().getInvoiceDownloadUrl(USER_ID, 10L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
        verifyNoInteractions(fileStorageService);
    }

    @Test
    void getInvoiceDownloadUrl_whenPaymentBelongsToAnotherUser_throwsPaymentNotFound() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(
                        List.of(
                                new Room(
                                        30L, 2, 1L, 2, 2, UUID.randomUUID(), LocalDateTime.now())));

        assertThatThrownBy(() -> bookingPaymentService().getInvoiceDownloadUrl(USER_ID, 10L))
                .isInstanceOf(BookingPaymentException.PaymentNotFoundException.class);
        verifyNoInteractions(fileStorageService);
    }

    @Test
    void getInvoiceDownloadUrl_whenInvoiceNotYetGenerated_throwsInvoiceNotAvailable() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));
        when(bookingPaymentRepository.findInvoiceKey(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingPaymentService().getInvoiceDownloadUrl(USER_ID, 10L))
                .isInstanceOf(BookingPaymentException.InvoiceNotAvailableException.class)
                .hasMessage("Facture pas encore disponible");
        verifyNoInteractions(fileStorageService);
    }

    @Test
    void getInvoiceDownloadUrl_whenInvoiceGenerated_returnsPresignedUrl() {
        BookingPayment payment = pendingPayment(30L, null, PaymentPlan.FULL);
        when(bookingPaymentRepository.findById(10L)).thenReturn(Optional.of(payment));
        when(roomRepository.findByIds(List.of(30L)))
                .thenReturn(List.of(new Room(30L, 2, 1L, 2, 2, USER_ID, LocalDateTime.now())));
        when(bookingPaymentRepository.findInvoiceKey(10L))
                .thenReturn(Optional.of("invoices/OMR-2026-100114.pdf"));
        when(fileStorageService.generatePresignedUrl("invoices/OMR-2026-100114.pdf"))
                .thenReturn("https://storage.example.com/signed-url");

        String result = bookingPaymentService().getInvoiceDownloadUrl(USER_ID, 10L);

        assertThat(result).isEqualTo("https://storage.example.com/signed-url");
    }

    private static long anyLongV() {
        return org.mockito.ArgumentMatchers.anyLong();
    }

    private static int anyIntV() {
        return org.mockito.ArgumentMatchers.anyInt();
    }

    private static <T> T any() {
        return org.mockito.ArgumentMatchers.any();
    }
}
