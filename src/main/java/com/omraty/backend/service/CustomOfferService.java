package com.omraty.backend.service;

import com.omraty.backend.entities.BookingPayment;
import com.omraty.backend.entities.CustomOffer;
import com.omraty.backend.entities.CustomOfferInstallment;
import com.omraty.backend.entities.Notification;
import com.omraty.backend.entities.OmraPackage;
import com.omraty.backend.entities.User;
import com.omraty.backend.entities.enums.CustomOfferInstallmentStatus;
import com.omraty.backend.entities.enums.CustomOfferStatus;
import com.omraty.backend.entities.enums.PaymentStatus;
import com.omraty.backend.exception.CustomOfferException;
import com.omraty.backend.exception.PackageException;
import com.omraty.backend.repository.AuthRepository;
import com.omraty.backend.repository.BookingPaymentRepository;
import com.omraty.backend.repository.CustomOfferInstallmentRepository;
import com.omraty.backend.repository.CustomOfferRepository;
import com.omraty.backend.repository.PackageRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Propositions préparées par un admin pour un client après un échange sur WhatsApp (voir migration
 * V69) : le client les reçoit par une notification « avec action » qui ouvre les conditions puis le
 * paiement, toujours complet, jusqu'à la date limite. Chaque tentative de paiement suit les délais
 * habituels (voir BookingPaymentService) ; une nouvelle tentative abandonne la précédente si elle
 * est encore en attente.
 *
 * <p>Paiement en plusieurs tranches (voir migration V76) : la proposition créée porte le montant à
 * payer tout de suite (tranche 1) et l'admin programme les suivantes. À sa date d'envoi, une fois
 * la tranche précédente payée, chaque tranche devient une nouvelle proposition notifiée au client
 * (voir {@link #processScheduledInstallment}) : l'app la paie comme les autres, sans mise à jour.
 * Si une tranche expire ou est annulée, les suivantes ne sont pas envoyées.
 */
@Service
public class CustomOfferService {

    private static final int MAX_TITLE_LENGTH = 255;
    private static final int MAX_DESCRIPTION_LENGTH = 2000;

    /** Tranche 1 comprise. */
    static final int MAX_INSTALLMENTS = 12;

    /** Paiement lancé et pas abandonné : la proposition compte parmi les réservations. */
    private static final Set<PaymentStatus> BOOKED_PAYMENT_STATUSES =
            Set.of(
                    PaymentStatus.PENDING,
                    PaymentStatus.PENDING_VERIFICATION,
                    PaymentStatus.CONFIRMED);

    private final CustomOfferRepository customOfferRepository;
    private final AuthRepository authRepository;
    private final PackageRepository packageRepository;
    private final BookingPaymentRepository bookingPaymentRepository;
    private final BookingPaymentService bookingPaymentService;
    private final NotificationService notificationService;
    private final CustomOfferInstallmentRepository installmentRepository;

    public CustomOfferService(
            CustomOfferRepository customOfferRepository,
            AuthRepository authRepository,
            PackageRepository packageRepository,
            BookingPaymentRepository bookingPaymentRepository,
            BookingPaymentService bookingPaymentService,
            NotificationService notificationService,
            CustomOfferInstallmentRepository installmentRepository) {
        this.customOfferRepository = customOfferRepository;
        this.authRepository = authRepository;
        this.packageRepository = packageRepository;
        this.bookingPaymentRepository = bookingPaymentRepository;
        this.bookingPaymentService = bookingPaymentService;
        this.notificationService = notificationService;
        this.installmentRepository = installmentRepository;
    }

    /**
     * Tranche programmée à la création (voir {@link #create}) : montant, date d'envoi au client et
     * date limite de paiement.
     */
    public record ScheduledInstallment(
            BigDecimal amount, LocalDateTime sendAt, LocalDateTime expiresAt) {}

    /**
     * Crée la proposition pour le client de ce numéro et lui envoie la notification qui ouvre son
     * paiement (dans l'app et en push).
     *
     * @throws CustomOfferException.InvalidCustomOfferRequestException si un champ est invalide ou
     *     si aucun client actif n'a ce numéro.
     */
    @Transactional
    public CustomOffer create(
            String phone,
            String title,
            String description,
            BigDecimal amount,
            Long packageId,
            LocalDateTime expiresAt) {
        return create(phone, title, description, amount, packageId, expiresAt, List.of());
    }

    /**
     * Comme {@link #create(String, String, String, BigDecimal, Long, LocalDateTime)}, avec des
     * tranches suivantes : amount est alors la tranche 1, payée tout de suite, et nextInstallments
     * sont envoyées plus tard (voir {@link #processScheduledInstallment}). Le libellé reçoit le
     * numéro de tranche, ex. « … (1/3) ».
     *
     * @throws CustomOfferException.InvalidCustomOfferRequestException si une tranche est invalide
     *     (montant, dates dans le futur et dans l'ordre, date limite après la date d'envoi).
     */
    @Transactional
    public CustomOffer create(
            String phone,
            String title,
            String description,
            BigDecimal amount,
            Long packageId,
            LocalDateTime expiresAt,
            List<ScheduledInstallment> nextInstallments) {
        List<ScheduledInstallment> next = nextInstallments == null ? List.of() : nextInstallments;
        if (title == null || title.isBlank() || title.length() > MAX_TITLE_LENGTH) {
            throw invalid("Le libellé est requis (" + MAX_TITLE_LENGTH + " caractères max)");
        }
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw invalid("La description dépasse " + MAX_DESCRIPTION_LENGTH + " caractères");
        }
        if (amount == null || amount.signum() <= 0) {
            throw invalid("Le montant doit être supérieur à 0");
        }
        if (expiresAt == null || !expiresAt.isAfter(LocalDateTime.now())) {
            throw invalid("La date limite doit être dans le futur");
        }
        validateNextInstallments(next);
        int count = next.size() + 1;
        String cleanTitle = next.isEmpty() ? title.trim() : withSequence(title.trim(), 1, count);
        if (cleanTitle.length() > MAX_TITLE_LENGTH) {
            throw invalid("Le libellé est trop long (" + MAX_TITLE_LENGTH + " caractères max)");
        }
        if (packageId != null && packageRepository.findById(packageId).isEmpty()) {
            throw new PackageException.PackageNotFoundException(
                    "Package introuvable (id=" + packageId + ")");
        }
        User client = findActiveClient(phone);
        String cleanDescription =
                description == null || description.isBlank() ? null : description.trim();
        CustomOffer offer =
                customOfferRepository.insert(
                        client.id(), cleanTitle, cleanDescription, amount, packageId, expiresAt);
        String message;
        if (next.isEmpty()) {
            message = cleanDescription != null ? cleanDescription : "المبلغ : " + formatMru(amount);
        } else {
            BigDecimal total = amount;
            installmentRepository.insertFirst(offer.id(), amount);
            for (int i = 0; i < next.size(); i++) {
                ScheduledInstallment installment = next.get(i);
                installmentRepository.insertScheduled(
                        offer.id(),
                        i + 2,
                        installment.amount(),
                        installment.sendAt(),
                        installment.expiresAt());
                total = total.add(installment.amount());
            }
            message =
                    (cleanDescription != null ? cleanDescription + "\n" : "")
                            + "الدفعة 1/"
                            + count
                            + " : "
                            + formatMru(amount)
                            + " — المبلغ الإجمالي : "
                            + formatMru(total);
        }
        notificationService.create(
                client.id(),
                offer.title(),
                message,
                Notification.ACTION_PAY_CUSTOM_OFFER,
                offer.id());
        return offer;
    }

    private static void validateNextInstallments(List<ScheduledInstallment> next) {
        if (next.size() + 1 > MAX_INSTALLMENTS) {
            throw invalid("Au maximum " + MAX_INSTALLMENTS + " tranches");
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime previousSendAt = null;
        for (int i = 0; i < next.size(); i++) {
            ScheduledInstallment installment = next.get(i);
            String label = "Tranche " + (i + 2) + " : ";
            if (installment == null
                    || installment.amount() == null
                    || installment.amount().signum() <= 0) {
                throw invalid(label + "le montant doit être supérieur à 0");
            }
            if (installment.sendAt() == null || !installment.sendAt().isAfter(now)) {
                throw invalid(label + "la date d'envoi doit être dans le futur");
            }
            if (installment.expiresAt() == null
                    || !installment.expiresAt().isAfter(installment.sendAt())) {
                throw invalid(label + "la date limite doit être après la date d'envoi");
            }
            if (previousSendAt != null && !installment.sendAt().isAfter(previousSendAt)) {
                throw invalid(
                        label + "la date d'envoi doit être après celle de la tranche " + (i + 1));
            }
            previousSendAt = installment.sendAt();
        }
    }

    // --- Tranches programmées ---

    /** Tranches pas encore envoyées, à examiner par CustomOfferInstallmentTask. */
    public List<Long> scheduledInstallmentIds() {
        return installmentRepository.findScheduled().stream()
                .map(CustomOfferInstallment::id)
                .toList();
    }

    /**
     * Examine une tranche programmée : envoyée au client (nouvelle proposition + notification) si
     * sa date d'envoi est passée et la tranche précédente payée ; annulée si la précédente a expiré
     * ou a été annulée ; sinon laissée en attente. Une transaction par tranche, ligne verrouillée :
     * jamais envoyée deux fois.
     *
     * @return true si la tranche vient d'être envoyée.
     */
    @Transactional
    public boolean processScheduledInstallment(long installmentId) {
        Optional<CustomOfferInstallment> locked =
                installmentRepository.lockIfScheduled(installmentId);
        if (locked.isEmpty()) {
            return false;
        }
        CustomOfferInstallment installment = locked.get();
        List<CustomOfferInstallment> plan =
                installmentRepository.findByRootOfferId(installment.rootOfferId());
        CustomOfferInstallment previous =
                plan.stream()
                        .filter(other -> other.sequence() == installment.sequence() - 1)
                        .findFirst()
                        .orElse(null);
        if (previous == null || previous.status() == CustomOfferInstallmentStatus.CANCELLED) {
            installmentRepository.cancel(installment.id());
            return false;
        }
        if (previous.status() == CustomOfferInstallmentStatus.SCHEDULED) {
            return false;
        }
        CustomOfferStatus previousStatus =
                customOfferRepository
                        .findById(previous.customOfferId())
                        .map(CustomOffer::status)
                        .orElse(CustomOfferStatus.CANCELLED);
        switch (previousStatus) {
            case PENDING -> {
                return false;
            }
            case EXPIRED, CANCELLED -> {
                installmentRepository.cancel(installment.id());
                return false;
            }
            case PAID -> {}
        }
        LocalDateTime now = LocalDateTime.now();
        if (installment.sendAt().isAfter(now)) {
            return false;
        }
        CustomOffer root =
                customOfferRepository
                        .findById(installment.rootOfferId())
                        .orElseThrow(() -> notFound(installment.rootOfferId()));
        // Envoyée en retard (tranche précédente payée après la date limite prévue) : le client
        // garde le même délai pour payer.
        LocalDateTime expiresAt =
                installment.expiresAt().isAfter(now)
                        ? installment.expiresAt()
                        : now.plus(Duration.between(installment.sendAt(), installment.expiresAt()));
        String title = withSequence(baseTitle(root.title()), installment.sequence(), plan.size());
        CustomOffer offer =
                customOfferRepository.insert(
                        root.userId(),
                        title.length() > MAX_TITLE_LENGTH
                                ? title.substring(0, MAX_TITLE_LENGTH)
                                : title,
                        root.description(),
                        installment.amount(),
                        root.packageId(),
                        expiresAt);
        installmentRepository.markSent(installment.id(), offer.id());
        BigDecimal total =
                plan.stream()
                        .map(CustomOfferInstallment::amount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal paidBefore =
                plan.stream()
                        .filter(other -> other.sequence() < installment.sequence())
                        .map(CustomOfferInstallment::amount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        notificationService.create(
                root.userId(),
                offer.title(),
                "حان موعد الدفعة "
                        + installment.sequence()
                        + "/"
                        + plan.size()
                        + " : "
                        + formatMru(installment.amount())
                        + " — المتبقي : "
                        + formatMru(total.subtract(paidBefore)),
                Notification.ACTION_PAY_CUSTOM_OFFER,
                offer.id());
        return true;
    }

    /**
     * Échéancier dont fait partie cette proposition (n'importe laquelle de ses tranches), vide si
     * elle est payée en une fois.
     */
    public Optional<CustomOfferSchedule> findSchedule(CustomOffer offer) {
        Optional<CustomOfferInstallment> installment =
                installmentRepository.findByCustomOfferId(offer.id());
        if (installment.isEmpty()) {
            return Optional.empty();
        }
        List<CustomOfferInstallment> plan =
                installmentRepository.findByRootOfferId(installment.get().rootOfferId());
        Map<Long, CustomOffer> offers = new HashMap<>();
        for (CustomOfferInstallment item : plan) {
            if (item.customOfferId() != null) {
                customOfferRepository
                        .findById(item.customOfferId())
                        .ifPresent(found -> offers.put(found.id(), found));
            }
        }
        return Optional.of(
                CustomOfferSchedule.build(installment.get().rootOfferId(), plan, offers));
    }

    /**
     * Échéancier de chacune de ces propositions qui en a un, par id de proposition (liste admin) :
     * offers doit contenir toutes les propositions (voir {@link #listAll}).
     */
    public Map<Long, CustomOfferSchedule> findSchedules(List<CustomOffer> offers) {
        Map<Long, CustomOffer> offersById =
                offers.stream().collect(Collectors.toMap(CustomOffer::id, Function.identity()));
        Map<Long, List<CustomOfferInstallment>> plans =
                installmentRepository.findAll().stream()
                        .collect(Collectors.groupingBy(CustomOfferInstallment::rootOfferId));
        Map<Long, CustomOfferSchedule> result = new HashMap<>();
        plans.forEach(
                (rootOfferId, plan) -> {
                    CustomOfferSchedule schedule =
                            CustomOfferSchedule.build(rootOfferId, plan, offersById);
                    for (CustomOfferInstallment item : plan) {
                        if (item.customOfferId() != null) {
                            result.put(item.customOfferId(), schedule);
                        }
                    }
                });
        return result;
    }

    /**
     * Annule les tranches pas encore envoyées de l'échéancier de cette proposition (les tranches
     * déjà envoyées gardent leur état ; une tranche en attente de paiement s'annule à part).
     *
     * @return le nombre de tranches annulées.
     * @throws CustomOfferException.CustomOfferStateException si aucune tranche n'est programmée.
     */
    @Transactional
    public int cancelScheduledInstallments(long offerId) {
        CustomOfferInstallment installment =
                installmentRepository
                        .findByCustomOfferId(offerId)
                        .orElseThrow(() -> state("Cette proposition n'a pas de tranches"));
        int cancelled = installmentRepository.cancelScheduled(installment.rootOfferId());
        if (cancelled == 0) {
            throw state("Aucune tranche programmée à annuler");
        }
        return cancelled;
    }

    /**
     * Nouvelle date limite d'une proposition envoyée mais pas encore payée (tranche comprise).
     *
     * @throws CustomOfferException.InvalidCustomOfferRequestException si la date n'est pas dans le
     *     futur.
     * @throws CustomOfferException.CustomOfferStateException si la proposition n'est plus en
     *     attente.
     */
    @Transactional
    public CustomOffer updateExpiresAt(long offerId, LocalDateTime expiresAt) {
        if (expiresAt == null || !expiresAt.isAfter(LocalDateTime.now())) {
            throw invalid("La date limite doit être dans le futur");
        }
        CustomOffer offer =
                customOfferRepository
                        .findByIdForUpdate(offerId)
                        .orElseThrow(() -> notFound(offerId));
        if (offer.status() != CustomOfferStatus.PENDING) {
            throw state("Seule une proposition en attente de paiement peut être modifiée");
        }
        return customOfferRepository
                .updateExpiresAt(offerId, expiresAt)
                .orElseThrow(
                        () ->
                                state(
                                        "Seule une proposition en attente de paiement peut être modifiée"));
    }

    /**
     * Modifie une tranche pas encore envoyée de l'échéancier de cette proposition : montant, date
     * d'envoi et date limite. La date d'envoi reste dans le futur et entre celles des tranches
     * voisines.
     *
     * @throws CustomOfferException.InvalidCustomOfferRequestException si une valeur est invalide.
     * @throws CustomOfferException.CustomOfferStateException si la tranche est déjà envoyée ou
     *     annulée.
     */
    @Transactional
    public CustomOfferInstallment updateScheduledInstallment(
            long offerId,
            int sequence,
            BigDecimal amount,
            LocalDateTime sendAt,
            LocalDateTime expiresAt) {
        CustomOfferInstallment anchor =
                installmentRepository
                        .findByCustomOfferId(offerId)
                        .orElseThrow(() -> state("Cette proposition n'a pas de tranches"));
        List<CustomOfferInstallment> plan =
                installmentRepository.findByRootOfferId(anchor.rootOfferId());
        CustomOfferInstallment target =
                plan.stream()
                        .filter(item -> item.sequence() == sequence)
                        .findFirst()
                        .orElseThrow(() -> invalid("Tranche " + sequence + " introuvable"));
        if (target.status() != CustomOfferInstallmentStatus.SCHEDULED) {
            throw state("Seule une tranche pas encore envoyée peut être modifiée");
        }
        String label = "Tranche " + sequence + " : ";
        if (amount == null || amount.signum() <= 0) {
            throw invalid(label + "le montant doit être supérieur à 0");
        }
        if (sendAt == null || !sendAt.isAfter(LocalDateTime.now())) {
            throw invalid(label + "la date d'envoi doit être dans le futur");
        }
        if (expiresAt == null || !expiresAt.isAfter(sendAt)) {
            throw invalid(label + "la date limite doit être après la date d'envoi");
        }
        for (CustomOfferInstallment other : plan) {
            if (other.sendAt() == null) {
                continue;
            }
            if (other.sequence() < sequence && !sendAt.isAfter(other.sendAt())) {
                throw invalid(
                        label
                                + "la date d'envoi doit être après celle de la tranche "
                                + other.sequence());
            }
            if (other.sequence() > sequence
                    && other.status() == CustomOfferInstallmentStatus.SCHEDULED
                    && !sendAt.isBefore(other.sendAt())) {
                throw invalid(
                        label
                                + "la date d'envoi doit être avant celle de la tranche "
                                + other.sequence());
            }
        }
        return installmentRepository
                .updateScheduled(target.id(), amount, sendAt, expiresAt)
                .orElseThrow(
                        () -> state("Seule une tranche pas encore envoyée peut être modifiée"));
    }

    /**
     * Remet en paiement une proposition expirée, jusqu'à une nouvelle date limite, et renvoie la
     * notification au client. Tranche d'un échéancier : si restoreNextInstallments, les tranches
     * suivantes annulées sans avoir été envoyées (arrêt automatique de l'échéancier, ou annulation
     * par l'admin) sont de nouveau programmées.
     *
     * @throws CustomOfferException.InvalidCustomOfferRequestException si la date n'est pas dans le
     *     futur.
     * @throws CustomOfferException.CustomOfferStateException si la proposition n'est pas expirée.
     */
    @Transactional
    public CustomOffer reactivate(
            long offerId, LocalDateTime expiresAt, boolean restoreNextInstallments) {
        if (expiresAt == null || !expiresAt.isAfter(LocalDateTime.now())) {
            throw invalid("La date limite doit être dans le futur");
        }
        CustomOffer offer =
                customOfferRepository
                        .findByIdForUpdate(offerId)
                        .orElseThrow(() -> notFound(offerId));
        if (offer.status() != CustomOfferStatus.EXPIRED) {
            throw state("Seule une proposition expirée peut être réactivée");
        }
        CustomOffer reactivated =
                customOfferRepository
                        .reactivate(offerId, expiresAt)
                        .orElseThrow(
                                () -> state("Seule une proposition expirée peut être réactivée"));
        Optional<CustomOfferInstallment> installment =
                installmentRepository.findByCustomOfferId(offerId);
        if (restoreNextInstallments && installment.isPresent()) {
            installmentRepository.restoreCancelledAfter(
                    installment.get().rootOfferId(), installment.get().sequence());
        }
        notificationService.create(
                reactivated.userId(),
                reactivated.title(),
                "المبلغ : " + formatMru(reactivated.amount()),
                Notification.ACTION_PAY_CUSTOM_OFFER,
                reactivated.id());
        return reactivated;
    }

    private static String withSequence(String title, int sequence, int count) {
        return title + " (" + sequence + "/" + count + ")";
    }

    /** Libellé saisi par l'admin, sans le « (1/N) » ajouté à la création. */
    private static String baseTitle(String rootTitle) {
        return rootTitle.replaceFirst("\\s*\\(1/\\d+\\)$", "");
    }

    private static String formatMru(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString() + " MRU";
    }

    /**
     * Notification simple (sans action) au client de ce numéro (voir AdminNotificationController).
     */
    public Notification notifyClient(String phone, String title, String message) {
        return notificationService.create(findActiveClient(phone).id(), title, message);
    }

    /** Propositions payables ou payées du client (« مشترياتي »). */
    public List<CustomOffer> listForUser(UUID userId) {
        return customOfferRepository.findVisibleByUserId(userId);
    }

    /** Ownership vérifiée : la proposition d'un autre client est traitée comme introuvable. */
    public CustomOffer getForUser(UUID userId, long id) {
        return customOfferRepository
                .findById(id)
                .filter(offer -> offer.userId().equals(userId))
                .orElseThrow(() -> notFound(id));
    }

    /** Dernière tentative de paiement de la proposition, s'il y en a une. */
    public Optional<BookingPayment> findPayment(CustomOffer offer) {
        return offer.bookingPaymentId() == null
                ? Optional.empty()
                : bookingPaymentRepository.findById(offer.bookingPaymentId());
    }

    /**
     * Lance le paiement de la proposition (conditions déjà acceptées dans l'app) : paiement complet
     * de son montant. Une tentative précédente encore en attente est abandonnée.
     *
     * @throws CustomOfferException.CustomOfferStateException si la proposition est déjà payée,
     *     annulée, expirée, ou si un paiement est en cours de vérification.
     */
    @Transactional
    public BookingPayment pay(
            UUID userId,
            long id,
            String paymentMethodCode,
            String acceptedTermsVersion,
            List<Long> acceptedTermIds,
            String acceptLanguage) {
        CustomOffer offer =
                customOfferRepository
                        .findByIdForUpdate(id)
                        .filter(found -> found.userId().equals(userId))
                        .orElseThrow(() -> notFound(id));
        switch (offer.status()) {
            case PAID -> throw state("Cette proposition est déjà payée");
            case CANCELLED, EXPIRED -> throw state("Cette proposition n'est plus disponible");
            case PENDING -> {}
        }
        if (offer.expiresAt().isBefore(LocalDateTime.now())) {
            throw state("Cette proposition a expiré");
        }
        abandonPendingAttempt(offer);
        OmraPackage pkg =
                offer.packageId() == null
                        ? null
                        : packageRepository.findById(offer.packageId()).orElse(null);
        BookingPayment payment =
                bookingPaymentService.createCustomOfferPaymentPlan(
                        offer.amount(), pkg, userId, paymentMethodCode);
        payment =
                bookingPaymentService.attachAcceptedTerms(
                        payment, acceptedTermsVersion, acceptedTermIds, acceptLanguage);
        customOfferRepository.attachPayment(offer.id(), payment.id());
        return payment;
    }

    // --- Administration ---

    public CustomOffer getById(long id) {
        return customOfferRepository.findById(id).orElseThrow(() -> notFound(id));
    }

    public List<CustomOffer> listAll() {
        return customOfferRepository.findAll();
    }

    /**
     * Propositions à afficher parmi les réservations de l'admin (GET /admin/bookings) : celles dont
     * le client a lancé le paiement, tant que cette tentative est en attente, à vérifier ou
     * confirmée — comme une chambre ou un lit, elle disparaît si le paiement expire (la proposition
     * reste dans « Propositions »). Datées du lancement du paiement.
     */
    public List<AdminPurchase> listAdminBookings() {
        List<AdminPurchase> bookings = new ArrayList<>();
        for (CustomOffer offer : customOfferRepository.findAll()) {
            Optional<BookingPayment> payment = findPayment(offer);
            if (payment.isEmpty() || !BOOKED_PAYMENT_STATUSES.contains(payment.get().status())) {
                continue;
            }
            User client = authRepository.findById(offer.userId()).orElse(null);
            String packageLabel =
                    offer.packageId() == null
                            ? null
                            : packageRepository
                                    .findById(offer.packageId())
                                    .map(OmraPackage::label)
                                    .orElse(null);
            bookings.add(
                    new AdminPurchase(
                            "offer-" + offer.id(),
                            offer.userId(),
                            client == null ? null : client.phone(),
                            client == null ? null : client.nni(),
                            new UserPurchase(
                                    0,
                                    0,
                                    offer.packageId() == null ? 0 : offer.packageId(),
                                    packageLabel,
                                    payment.get().createdAt(),
                                    null,
                                    bookingPaymentService.toPurchasePayment(
                                            payment.get(), List.of()),
                                    List.of()),
                            null,
                            offer));
        }
        return bookings;
    }

    /**
     * Annule une proposition encore en attente (et sa tentative de paiement en attente).
     *
     * @throws CustomOfferException.CustomOfferStateException si elle n'est plus en attente ou si un
     *     paiement est en cours de vérification.
     */
    @Transactional
    public CustomOffer cancel(long id) {
        CustomOffer offer =
                customOfferRepository.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
        if (offer.status() != CustomOfferStatus.PENDING) {
            throw state("Seule une proposition en attente peut être annulée");
        }
        abandonPendingAttempt(offer);
        CustomOffer cancelled = customOfferRepository.cancel(id).orElseThrow(() -> notFound(id));
        // Tranche d'un échéancier : les suivantes ne seront pas envoyées.
        installmentRepository
                .findByCustomOfferId(id)
                .ifPresent(
                        installment ->
                                installmentRepository.cancelScheduled(installment.rootOfferId()));
        return cancelled;
    }

    /** Date limite dépassée sans paiement : expirées (voir CustomOfferExpirationTask). */
    public int expireOverdue() {
        return customOfferRepository.expireOverdue();
    }

    /**
     * Une tentative encore en attente (le client n'a pas payé) est abandonnée ; un paiement en
     * cours de vérification ou confirmé bloque l'opération.
     */
    private void abandonPendingAttempt(CustomOffer offer) {
        Optional<BookingPayment> previous = findPayment(offer);
        if (previous.isEmpty()) {
            return;
        }
        PaymentStatus status = previous.get().status();
        if (status == PaymentStatus.CONFIRMED) {
            throw state("Cette proposition est déjà payée");
        }
        if (status == PaymentStatus.PENDING_VERIFICATION) {
            throw state("Un paiement de cette proposition est en cours de vérification");
        }
        if (status == PaymentStatus.PENDING) {
            bookingPaymentRepository.markExpiredIfPending(previous.get().id());
        }
    }

    private User findActiveClient(String phone) {
        return authRepository
                .findByPhone(PhoneNumbers.normalize(phone))
                .filter(user -> user.deletedAt() == null)
                .orElseThrow(() -> invalid("Aucun client avec ce numéro de téléphone"));
    }

    private static CustomOfferException.CustomOfferNotFoundException notFound(long id) {
        return new CustomOfferException.CustomOfferNotFoundException(
                "Proposition introuvable (id=" + id + ")");
    }

    private static CustomOfferException.InvalidCustomOfferRequestException invalid(String message) {
        return new CustomOfferException.InvalidCustomOfferRequestException(message);
    }

    private static CustomOfferException.CustomOfferStateException state(String message) {
        return new CustomOfferException.CustomOfferStateException(message);
    }
}
