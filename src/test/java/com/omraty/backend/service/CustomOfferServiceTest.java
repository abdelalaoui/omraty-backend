package com.omraty.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.omraty.backend.entities.BookingPayment;
import com.omraty.backend.entities.CustomOffer;
import com.omraty.backend.entities.CustomOfferInstallment;
import com.omraty.backend.entities.Notification;
import com.omraty.backend.entities.User;
import com.omraty.backend.entities.enums.CustomOfferInstallmentStatus;
import com.omraty.backend.entities.enums.CustomOfferStatus;
import com.omraty.backend.entities.enums.PaymentPlan;
import com.omraty.backend.entities.enums.PaymentStatus;
import com.omraty.backend.exception.CustomOfferException;
import com.omraty.backend.repository.AuthRepository;
import com.omraty.backend.repository.BookingPaymentRepository;
import com.omraty.backend.repository.CustomOfferInstallmentRepository;
import com.omraty.backend.repository.CustomOfferRepository;
import com.omraty.backend.repository.PackageRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CustomOfferServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final BigDecimal AMOUNT = new BigDecimal("600000");

    @Mock private CustomOfferRepository customOfferRepository;
    @Mock private AuthRepository authRepository;
    @Mock private PackageRepository packageRepository;
    @Mock private BookingPaymentRepository bookingPaymentRepository;
    @Mock private BookingPaymentService bookingPaymentService;
    @Mock private NotificationService notificationService;
    @Mock private CustomOfferInstallmentRepository installmentRepository;

    private CustomOfferService customOfferService;

    @BeforeEach
    void setUp() {
        customOfferService =
                new CustomOfferService(
                        customOfferRepository,
                        authRepository,
                        packageRepository,
                        bookingPaymentRepository,
                        bookingPaymentService,
                        notificationService,
                        installmentRepository);
    }

    private static User client() {
        return new User(
                USER_ID,
                "+22236000000",
                null,
                "MALE",
                "1111111111",
                null,
                true,
                LocalDateTime.now(),
                "USER",
                null);
    }

    private static CustomOffer offer(
            CustomOfferStatus status, LocalDateTime expiresAt, Long paymentId) {
        return new CustomOffer(
                5L,
                USER_ID,
                "Deux chambres pour 7 personnes",
                null,
                AMOUNT,
                null,
                expiresAt,
                status,
                paymentId,
                LocalDateTime.now());
    }

    private static BookingPayment payment(long id, PaymentStatus status) {
        return new BookingPayment(
                id,
                null,
                null,
                null,
                PaymentPlan.FULL,
                status,
                AMOUNT,
                null,
                null,
                null,
                LocalDateTime.now().plusMinutes(15),
                LocalDateTime.now());
    }

    @Test
    void create_findsTheClientByLocalNumberAndSendsANotificationThatOpensThePayment() {
        when(authRepository.findByPhone("+22236000000")).thenReturn(Optional.of(client()));
        LocalDateTime deadline = LocalDateTime.now().plusDays(2);
        CustomOffer created = offer(CustomOfferStatus.PENDING, deadline, null);
        when(customOfferRepository.insert(
                        USER_ID, "Deux chambres pour 7 personnes", null, AMOUNT, null, deadline))
                .thenReturn(created);

        CustomOffer result =
                customOfferService.create(
                        "36 00 00 00",
                        " Deux chambres pour 7 personnes ",
                        "  ",
                        AMOUNT,
                        null,
                        deadline);

        assertThat(result).isEqualTo(created);
        verify(notificationService)
                .create(
                        eq(USER_ID),
                        eq("Deux chambres pour 7 personnes"),
                        anyString(),
                        eq(Notification.ACTION_PAY_CUSTOM_OFFER),
                        eq(5L));
    }

    @Test
    void create_withUnknownNumber_isRefusedWithoutNotification() {
        when(authRepository.findByPhone("+22236000000")).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () ->
                                customOfferService.create(
                                        "36000000",
                                        "Titre",
                                        null,
                                        AMOUNT,
                                        null,
                                        LocalDateTime.now().plusDays(1)))
                .isInstanceOf(CustomOfferException.InvalidCustomOfferRequestException.class);
        verify(notificationService, never())
                .create(any(), anyString(), anyString(), anyString(), eq(5L));
    }

    @Test
    void pay_createsAFullPaymentOfTheAmountAndAttachesIt() {
        when(customOfferRepository.findByIdForUpdate(5L))
                .thenReturn(
                        Optional.of(
                                offer(
                                        CustomOfferStatus.PENDING,
                                        LocalDateTime.now().plusDays(1),
                                        null)));
        BookingPayment created = payment(70L, PaymentStatus.PENDING);
        when(bookingPaymentService.createCustomOfferPaymentPlan(AMOUNT, null, USER_ID, "BANKILY"))
                .thenReturn(created);
        when(bookingPaymentService.attachAcceptedTerms(created, "v1", null, "ar"))
                .thenReturn(created);

        BookingPayment result = customOfferService.pay(USER_ID, 5L, "BANKILY", "v1", null, "ar");

        assertThat(result).isEqualTo(created);
        verify(customOfferRepository).attachPayment(5L, 70L);
    }

    @Test
    void pay_abandonsAPreviousAttemptStillPending() {
        when(customOfferRepository.findByIdForUpdate(5L))
                .thenReturn(
                        Optional.of(
                                offer(
                                        CustomOfferStatus.PENDING,
                                        LocalDateTime.now().plusDays(1),
                                        60L)));
        when(bookingPaymentRepository.findById(60L))
                .thenReturn(Optional.of(payment(60L, PaymentStatus.PENDING)));
        BookingPayment created = payment(70L, PaymentStatus.PENDING);
        when(bookingPaymentService.createCustomOfferPaymentPlan(AMOUNT, null, USER_ID, "MOOV"))
                .thenReturn(created);
        when(bookingPaymentService.attachAcceptedTerms(created, null, null, null))
                .thenReturn(created);

        customOfferService.pay(USER_ID, 5L, "MOOV", null, null, null);

        verify(bookingPaymentRepository).markExpiredIfPending(60L);
    }

    @Test
    void listAdminBookings_keepsOffersWhosePaymentIsLaunchedAndNotAbandoned() {
        CustomOffer paid = offer(CustomOfferStatus.PAID, LocalDateTime.now().plusDays(1), 60L);
        CustomOffer abandoned =
                new CustomOffer(
                        6L,
                        USER_ID,
                        "Abandonnée",
                        null,
                        AMOUNT,
                        null,
                        LocalDateTime.now().plusDays(1),
                        CustomOfferStatus.PENDING,
                        61L,
                        LocalDateTime.now());
        CustomOffer notStarted =
                new CustomOffer(
                        7L,
                        USER_ID,
                        "Pas lancée",
                        null,
                        AMOUNT,
                        null,
                        LocalDateTime.now().plusDays(1),
                        CustomOfferStatus.PENDING,
                        null,
                        LocalDateTime.now());
        when(customOfferRepository.findAll()).thenReturn(List.of(paid, abandoned, notStarted));
        BookingPayment confirmed = payment(60L, PaymentStatus.CONFIRMED);
        when(bookingPaymentRepository.findById(60L)).thenReturn(Optional.of(confirmed));
        when(bookingPaymentRepository.findById(61L))
                .thenReturn(Optional.of(payment(61L, PaymentStatus.EXPIRED)));
        when(authRepository.findById(USER_ID)).thenReturn(Optional.of(client()));
        UserPurchasePayment purchasePayment = mock(UserPurchasePayment.class);
        when(bookingPaymentService.toPurchasePayment(confirmed, List.of()))
                .thenReturn(purchasePayment);

        List<AdminPurchase> bookings = customOfferService.listAdminBookings();

        assertThat(bookings).hasSize(1);
        assertThat(bookings.get(0).id()).isEqualTo("offer-5");
        assertThat(bookings.get(0).userPhone()).isEqualTo("+22236000000");
        assertThat(bookings.get(0).customOffer()).isEqualTo(paid);
        assertThat(bookings.get(0).purchase().payment()).isSameAs(purchasePayment);
        assertThat(bookings.get(0).purchase().createdAt()).isEqualTo(confirmed.createdAt());
    }

    @Test
    void pay_whileAPaymentIsUnderVerification_isRefused() {
        when(customOfferRepository.findByIdForUpdate(5L))
                .thenReturn(
                        Optional.of(
                                offer(
                                        CustomOfferStatus.PENDING,
                                        LocalDateTime.now().plusDays(1),
                                        60L)));
        when(bookingPaymentRepository.findById(60L))
                .thenReturn(Optional.of(payment(60L, PaymentStatus.PENDING_VERIFICATION)));

        assertThatThrownBy(() -> customOfferService.pay(USER_ID, 5L, "MOOV", null, null, null))
                .isInstanceOf(CustomOfferException.CustomOfferStateException.class);
        verify(bookingPaymentService, never())
                .createCustomOfferPaymentPlan(any(), any(), any(), any());
    }

    @Test
    void pay_afterTheDeadline_isRefused() {
        when(customOfferRepository.findByIdForUpdate(5L))
                .thenReturn(
                        Optional.of(
                                offer(
                                        CustomOfferStatus.PENDING,
                                        LocalDateTime.now().minusMinutes(1),
                                        null)));

        assertThatThrownBy(() -> customOfferService.pay(USER_ID, 5L, "MOOV", null, null, null))
                .isInstanceOf(CustomOfferException.CustomOfferStateException.class);
    }

    @Test
    void pay_offerOfAnotherClient_isNotFound() {
        CustomOffer other =
                new CustomOffer(
                        5L,
                        UUID.randomUUID(),
                        "Titre",
                        null,
                        AMOUNT,
                        null,
                        LocalDateTime.now().plusDays(1),
                        CustomOfferStatus.PENDING,
                        null,
                        LocalDateTime.now());
        when(customOfferRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(other));

        assertThatThrownBy(() -> customOfferService.pay(USER_ID, 5L, "MOOV", null, null, null))
                .isInstanceOf(CustomOfferException.CustomOfferNotFoundException.class);
    }

    @Test
    void cancel_paidOffer_isRefused() {
        when(customOfferRepository.findByIdForUpdate(5L))
                .thenReturn(
                        Optional.of(
                                offer(
                                        CustomOfferStatus.PAID,
                                        LocalDateTime.now().plusDays(1),
                                        60L)));

        assertThatThrownBy(() -> customOfferService.cancel(5L))
                .isInstanceOf(CustomOfferException.CustomOfferStateException.class);
    }

    // --- Paiement en plusieurs tranches ---

    private static final BigDecimal FIRST = new BigDecimal("200000");
    private static final BigDecimal SECOND = new BigDecimal("150000");

    private static CustomOffer planOffer(
            long id, String title, BigDecimal amount, CustomOfferStatus status) {
        return new CustomOffer(
                id,
                USER_ID,
                title,
                "Hôtel près du Haram",
                amount,
                null,
                LocalDateTime.now().plusDays(2),
                status,
                null,
                LocalDateTime.now());
    }

    private static CustomOfferInstallment first() {
        return new CustomOfferInstallment(
                20L, 1L, 1, FIRST, null, null, CustomOfferInstallmentStatus.SENT, 1L);
    }

    private static CustomOfferInstallment second(LocalDateTime sendAt) {
        return new CustomOfferInstallment(
                21L,
                1L,
                2,
                SECOND,
                sendAt,
                sendAt.plusDays(5),
                CustomOfferInstallmentStatus.SCHEDULED,
                null);
    }

    @Test
    void create_withInstallments_numbersTheTitleAndSchedulesTheNextOnes() {
        when(authRepository.findByPhone("+22236000000")).thenReturn(Optional.of(client()));
        LocalDateTime deadline = LocalDateTime.now().plusDays(2);
        LocalDateTime sendAt = LocalDateTime.now().plusDays(30);
        CustomOffer created = planOffer(1L, "Omra famille (1/3)", FIRST, CustomOfferStatus.PENDING);
        when(customOfferRepository.insert(
                        USER_ID, "Omra famille (1/3)", null, FIRST, null, deadline))
                .thenReturn(created);

        customOfferService.create(
                "36000000",
                "Omra famille",
                null,
                FIRST,
                null,
                deadline,
                List.of(
                        new CustomOfferService.ScheduledInstallment(
                                SECOND, sendAt, sendAt.plusDays(5)),
                        new CustomOfferService.ScheduledInstallment(
                                SECOND, sendAt.plusDays(30), sendAt.plusDays(35))));

        verify(installmentRepository).insertFirst(1L, FIRST);
        verify(installmentRepository).insertScheduled(1L, 2, SECOND, sendAt, sendAt.plusDays(5));
        verify(installmentRepository)
                .insertScheduled(1L, 3, SECOND, sendAt.plusDays(30), sendAt.plusDays(35));
        verify(notificationService)
                .create(
                        eq(USER_ID),
                        eq("Omra famille (1/3)"),
                        eq("الدفعة 1/3 : 200000 MRU — المبلغ الإجمالي : 500000 MRU"),
                        eq(Notification.ACTION_PAY_CUSTOM_OFFER),
                        eq(1L));
    }

    @Test
    void create_withAnInstallmentSentInThePast_isRefused() {
        LocalDateTime past = LocalDateTime.now().minusHours(1);

        assertThatThrownBy(
                        () ->
                                customOfferService.create(
                                        "36000000",
                                        "Omra famille",
                                        null,
                                        FIRST,
                                        null,
                                        LocalDateTime.now().plusDays(2),
                                        List.of(
                                                new CustomOfferService.ScheduledInstallment(
                                                        SECOND, past, past.plusDays(5)))))
                .isInstanceOf(CustomOfferException.InvalidCustomOfferRequestException.class)
                .hasMessageContaining("Tranche 2");
        verify(customOfferRepository, never())
                .insert(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void processScheduledInstallment_whenDueAndPreviousPaid_sendsANewOfferToTheClient() {
        LocalDateTime sendAt = LocalDateTime.now().minusMinutes(1);
        CustomOfferInstallment second = second(sendAt);
        when(installmentRepository.lockIfScheduled(21L)).thenReturn(Optional.of(second));
        when(installmentRepository.findByRootOfferId(1L)).thenReturn(List.of(first(), second));
        when(customOfferRepository.findById(1L))
                .thenReturn(
                        Optional.of(
                                planOffer(
                                        1L, "Omra famille (1/2)", FIRST, CustomOfferStatus.PAID)));
        CustomOffer sent = planOffer(2L, "Omra famille (2/2)", SECOND, CustomOfferStatus.PENDING);
        when(customOfferRepository.insert(
                        USER_ID,
                        "Omra famille (2/2)",
                        "Hôtel près du Haram",
                        SECOND,
                        null,
                        sendAt.plusDays(5)))
                .thenReturn(sent);

        assertThat(customOfferService.processScheduledInstallment(21L)).isTrue();

        verify(installmentRepository).markSent(21L, 2L);
        verify(notificationService)
                .create(
                        eq(USER_ID),
                        eq("Omra famille (2/2)"),
                        eq("حان موعد الدفعة 2/2 : 150000 MRU — المتبقي : 150000 MRU"),
                        eq(Notification.ACTION_PAY_CUSTOM_OFFER),
                        eq(2L));
    }

    @Test
    void processScheduledInstallment_whilePreviousIsUnpaid_waits() {
        CustomOfferInstallment second = second(LocalDateTime.now().minusMinutes(1));
        when(installmentRepository.lockIfScheduled(21L)).thenReturn(Optional.of(second));
        when(installmentRepository.findByRootOfferId(1L)).thenReturn(List.of(first(), second));
        when(customOfferRepository.findById(1L))
                .thenReturn(
                        Optional.of(
                                planOffer(
                                        1L,
                                        "Omra famille (1/2)",
                                        FIRST,
                                        CustomOfferStatus.PENDING)));

        assertThat(customOfferService.processScheduledInstallment(21L)).isFalse();

        verify(installmentRepository, never()).markSent(any(Long.class), any(Long.class));
        verify(installmentRepository, never()).cancel(21L);
    }

    @Test
    void processScheduledInstallment_whenPreviousExpired_cancelsIt() {
        CustomOfferInstallment second = second(LocalDateTime.now().plusDays(3));
        when(installmentRepository.lockIfScheduled(21L)).thenReturn(Optional.of(second));
        when(installmentRepository.findByRootOfferId(1L)).thenReturn(List.of(first(), second));
        when(customOfferRepository.findById(1L))
                .thenReturn(
                        Optional.of(
                                planOffer(
                                        1L,
                                        "Omra famille (1/2)",
                                        FIRST,
                                        CustomOfferStatus.EXPIRED)));

        assertThat(customOfferService.processScheduledInstallment(21L)).isFalse();

        verify(installmentRepository).cancel(21L);
        verify(notificationService, never())
                .create(any(), anyString(), anyString(), anyString(), any(Long.class));
    }

    @Test
    void processScheduledInstallment_beforeItsDate_waits() {
        CustomOfferInstallment second = second(LocalDateTime.now().plusDays(3));
        when(installmentRepository.lockIfScheduled(21L)).thenReturn(Optional.of(second));
        when(installmentRepository.findByRootOfferId(1L)).thenReturn(List.of(first(), second));
        when(customOfferRepository.findById(1L))
                .thenReturn(
                        Optional.of(
                                planOffer(
                                        1L, "Omra famille (1/2)", FIRST, CustomOfferStatus.PAID)));

        assertThat(customOfferService.processScheduledInstallment(21L)).isFalse();

        verify(installmentRepository, never()).markSent(any(Long.class), any(Long.class));
    }

    @Test
    void cancel_ofAnInstallmentOffer_cancelsTheNextScheduledOnes() {
        when(customOfferRepository.findByIdForUpdate(1L))
                .thenReturn(
                        Optional.of(
                                planOffer(
                                        1L,
                                        "Omra famille (1/2)",
                                        FIRST,
                                        CustomOfferStatus.PENDING)));
        when(customOfferRepository.cancel(1L))
                .thenReturn(
                        Optional.of(
                                planOffer(
                                        1L,
                                        "Omra famille (1/2)",
                                        FIRST,
                                        CustomOfferStatus.CANCELLED)));
        when(installmentRepository.findByCustomOfferId(1L)).thenReturn(Optional.of(first()));

        customOfferService.cancel(1L);

        verify(installmentRepository).cancelScheduled(1L);
    }

    // --- Modification ---

    private static CustomOfferInstallment third(LocalDateTime sendAt) {
        return new CustomOfferInstallment(
                22L,
                1L,
                3,
                SECOND,
                sendAt,
                sendAt.plusDays(5),
                CustomOfferInstallmentStatus.SCHEDULED,
                null);
    }

    @Test
    void updateScheduledInstallment_changesTheAmountAndDatesOfAScheduledTranche() {
        LocalDateTime sendAt = LocalDateTime.now().plusDays(10);
        LocalDateTime newSendAt = LocalDateTime.now().plusDays(20);
        when(installmentRepository.findByCustomOfferId(1L)).thenReturn(Optional.of(first()));
        when(installmentRepository.findByRootOfferId(1L))
                .thenReturn(List.of(first(), second(sendAt), third(sendAt.plusDays(30))));
        when(installmentRepository.updateScheduled(21L, FIRST, newSendAt, newSendAt.plusDays(3)))
                .thenReturn(Optional.of(second(newSendAt)));

        customOfferService.updateScheduledInstallment(
                1L, 2, FIRST, newSendAt, newSendAt.plusDays(3));

        verify(installmentRepository).updateScheduled(21L, FIRST, newSendAt, newSendAt.plusDays(3));
    }

    @Test
    void updateScheduledInstallment_afterTheNextTranche_isRefused() {
        LocalDateTime sendAt = LocalDateTime.now().plusDays(10);
        when(installmentRepository.findByCustomOfferId(1L)).thenReturn(Optional.of(first()));
        when(installmentRepository.findByRootOfferId(1L))
                .thenReturn(List.of(first(), second(sendAt), third(sendAt.plusDays(30))));

        assertThatThrownBy(
                        () ->
                                customOfferService.updateScheduledInstallment(
                                        1L, 2, SECOND, sendAt.plusDays(40), sendAt.plusDays(45)))
                .isInstanceOf(CustomOfferException.InvalidCustomOfferRequestException.class)
                .hasMessageContaining("tranche 3");
        verify(installmentRepository, never())
                .updateScheduled(any(Long.class), any(), any(), any());
    }

    @Test
    void updateScheduledInstallment_ofASentTranche_isRefused() {
        CustomOfferInstallment sent =
                new CustomOfferInstallment(
                        21L,
                        1L,
                        2,
                        SECOND,
                        LocalDateTime.now().minusDays(1),
                        LocalDateTime.now().plusDays(4),
                        CustomOfferInstallmentStatus.SENT,
                        2L);
        when(installmentRepository.findByCustomOfferId(1L)).thenReturn(Optional.of(first()));
        when(installmentRepository.findByRootOfferId(1L)).thenReturn(List.of(first(), sent));
        LocalDateTime later = LocalDateTime.now().plusDays(10);

        assertThatThrownBy(
                        () ->
                                customOfferService.updateScheduledInstallment(
                                        1L, 2, SECOND, later, later.plusDays(5)))
                .isInstanceOf(CustomOfferException.CustomOfferStateException.class);
    }

    @Test
    void updateExpiresAt_movesTheDeadlineOfAPendingOffer() {
        LocalDateTime deadline = LocalDateTime.now().plusDays(7);
        when(customOfferRepository.findByIdForUpdate(5L))
                .thenReturn(
                        Optional.of(
                                offer(
                                        CustomOfferStatus.PENDING,
                                        LocalDateTime.now().plusDays(1),
                                        null)));
        CustomOffer updated = offer(CustomOfferStatus.PENDING, deadline, null);
        when(customOfferRepository.updateExpiresAt(5L, deadline)).thenReturn(Optional.of(updated));

        assertThat(customOfferService.updateExpiresAt(5L, deadline)).isEqualTo(updated);
    }

    @Test
    void updateExpiresAt_ofAPaidOffer_isRefused() {
        when(customOfferRepository.findByIdForUpdate(5L))
                .thenReturn(
                        Optional.of(
                                offer(
                                        CustomOfferStatus.PAID,
                                        LocalDateTime.now().plusDays(1),
                                        60L)));

        assertThatThrownBy(
                        () ->
                                customOfferService.updateExpiresAt(
                                        5L, LocalDateTime.now().plusDays(7)))
                .isInstanceOf(CustomOfferException.CustomOfferStateException.class);
        verify(customOfferRepository, never()).updateExpiresAt(any(Long.class), any());
    }

    // --- Réactivation ---

    @Test
    void reactivate_reopensAnExpiredTrancheRestoresTheNextOnesAndNotifiesTheClient() {
        LocalDateTime deadline = LocalDateTime.now().plusDays(3);
        CustomOffer expired =
                planOffer(2L, "Omra famille (2/3)", SECOND, CustomOfferStatus.EXPIRED);
        CustomOffer reopened =
                planOffer(2L, "Omra famille (2/3)", SECOND, CustomOfferStatus.PENDING);
        when(customOfferRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(expired));
        when(customOfferRepository.reactivate(2L, deadline)).thenReturn(Optional.of(reopened));
        when(installmentRepository.findByCustomOfferId(2L))
                .thenReturn(
                        Optional.of(
                                new CustomOfferInstallment(
                                        21L,
                                        1L,
                                        2,
                                        SECOND,
                                        LocalDateTime.now().minusDays(1),
                                        LocalDateTime.now().minusHours(1),
                                        CustomOfferInstallmentStatus.SENT,
                                        2L)));

        assertThat(customOfferService.reactivate(2L, deadline, true)).isEqualTo(reopened);

        verify(installmentRepository).restoreCancelledAfter(1L, 2);
        verify(notificationService)
                .create(
                        eq(USER_ID),
                        eq("Omra famille (2/3)"),
                        eq("المبلغ : 150000 MRU"),
                        eq(Notification.ACTION_PAY_CUSTOM_OFFER),
                        eq(2L));
    }

    @Test
    void reactivate_withoutRestore_leavesTheNextTranchesCancelled() {
        LocalDateTime deadline = LocalDateTime.now().plusDays(3);
        CustomOffer expired =
                planOffer(2L, "Omra famille (2/3)", SECOND, CustomOfferStatus.EXPIRED);
        when(customOfferRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(expired));
        when(customOfferRepository.reactivate(2L, deadline))
                .thenReturn(
                        Optional.of(
                                planOffer(
                                        2L,
                                        "Omra famille (2/3)",
                                        SECOND,
                                        CustomOfferStatus.PENDING)));

        customOfferService.reactivate(2L, deadline, false);

        verify(installmentRepository, never())
                .restoreCancelledAfter(any(Long.class), any(Integer.class));
    }

    @Test
    void reactivate_ofAPendingOffer_isRefused() {
        when(customOfferRepository.findByIdForUpdate(5L))
                .thenReturn(
                        Optional.of(
                                offer(
                                        CustomOfferStatus.PENDING,
                                        LocalDateTime.now().plusDays(1),
                                        null)));

        assertThatThrownBy(
                        () ->
                                customOfferService.reactivate(
                                        5L, LocalDateTime.now().plusDays(3), true))
                .isInstanceOf(CustomOfferException.CustomOfferStateException.class);
        verify(customOfferRepository, never()).reactivate(any(Long.class), any());
    }
}
