package com.omraty.backend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omraty.backend.dto.response.BookingTermItemResponse;
import com.omraty.backend.entities.Bed;
import com.omraty.backend.entities.BookingInstallment;
import com.omraty.backend.entities.BookingPayment;
import com.omraty.backend.entities.CustomOffer;
import com.omraty.backend.entities.CustomOfferInstallment;
import com.omraty.backend.entities.OmraPackage;
import com.omraty.backend.entities.Room;
import com.omraty.backend.entities.User;
import com.omraty.backend.entities.VipRequest;
import com.omraty.backend.entities.enums.PaymentPlan;
import com.omraty.backend.entities.enums.PaymentStatus;
import com.omraty.backend.exception.BookingPaymentException;
import com.omraty.backend.repository.AuthRepository;
import com.omraty.backend.repository.BedRepository;
import com.omraty.backend.repository.BookingInstallmentRepository;
import com.omraty.backend.repository.BookingPaymentRepository;
import com.omraty.backend.repository.CustomOfferInstallmentRepository;
import com.omraty.backend.repository.CustomOfferRepository;
import com.omraty.backend.repository.PackageRepository;
import com.omraty.backend.repository.RoomRepository;
import com.omraty.backend.repository.VipRequestRepository;
import com.omraty.backend.storage.FileStorageService;
import com.openhtmltopdf.bidi.support.ICUBidiReorderer;
import com.openhtmltopdf.bidi.support.ICUBidiSplitter;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Génère et stocke la facture PDF d'un achat, une fois celui-ci intégralement payé (voir migration
 * V39 : invoice_key/invoice_number/invoice_generated_at sur booking_payment, et V40 : séquence
 * invoice_number_seq pour la numérotation, voir {@link #buildInvoiceNumber}). Jamais de reçu
 * intermédiaire par tranche : plan FULL, la facture part dès la confirmation ; plan INSTALLMENTS,
 * seulement une fois les 3 tranches payées. Proposition payée en plusieurs tranches (migration V76)
 * : chaque tranche est une proposition payée en une fois, avec sa propre facture, qui reprend
 * l'échéancier complet (total, payé, reste à payer).
 *
 * <p>Best-effort : une erreur de génération/stockage est logguée mais ne remonte jamais à
 * l'appelant (voir {@link #generateIfFullyPaid}), pour ne jamais faire échouer la confirmation du
 * paiement ou le marquage d'une tranche à cause d'un problème côté facturation.
 */
@Service
public class InvoiceService {

    private static final Logger log = LoggerFactory.getLogger(InvoiceService.class);

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String CURRENCY = "MRU";
    private static final String INVOICE_SUBDIR = "invoices";
    // Police des conditions acceptées (souvent en arabe, que Helvetica n'a pas) : Amiri, licence
    // OFL (voir resources/fonts/Amiri-OFL.txt).
    private static final String TERMS_FONT_RESOURCE = "/fonts/Amiri-Regular.ttf";
    private static final String TERMS_FONT_FAMILY = "Amiri";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final BookingPaymentRepository bookingPaymentRepository;
    private final BookingInstallmentRepository bookingInstallmentRepository;
    private final AuthRepository authRepository;
    private final RoomRepository roomRepository;
    private final BedRepository bedRepository;
    private final VipRequestRepository vipRequestRepository;
    private final PackageRepository packageRepository;
    private final CustomOfferRepository customOfferRepository;
    private final CustomOfferInstallmentRepository customOfferInstallmentRepository;
    private final FileStorageService fileStorageService;
    private final String letterheadBase64;

    public InvoiceService(
            BookingPaymentRepository bookingPaymentRepository,
            BookingInstallmentRepository bookingInstallmentRepository,
            AuthRepository authRepository,
            RoomRepository roomRepository,
            BedRepository bedRepository,
            VipRequestRepository vipRequestRepository,
            PackageRepository packageRepository,
            FileStorageService fileStorageService,
            CustomOfferRepository customOfferRepository,
            CustomOfferInstallmentRepository customOfferInstallmentRepository) {
        this.bookingPaymentRepository = bookingPaymentRepository;
        this.bookingInstallmentRepository = bookingInstallmentRepository;
        this.authRepository = authRepository;
        this.roomRepository = roomRepository;
        this.bedRepository = bedRepository;
        this.vipRequestRepository = vipRequestRepository;
        this.packageRepository = packageRepository;
        this.fileStorageService = fileStorageService;
        this.customOfferRepository = customOfferRepository;
        this.customOfferInstallmentRepository = customOfferInstallmentRepository;
        this.letterheadBase64 = loadLetterheadBase64();
    }

    private static String loadLetterheadBase64() {
        try (InputStream stream =
                InvoiceService.class.getResourceAsStream("/invoice/letterhead.png")) {
            if (stream == null) {
                throw new IOException("Ressource /invoice/letterhead.png introuvable");
            }
            return Base64.getEncoder().encodeToString(stream.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("Impossible de charger le papier à en-tête", e);
        }
    }

    /**
     * Vérifie si {@code paymentId} vient de passer à intégralement payé et, si oui, génère et
     * stocke sa facture — jamais avant, jamais deux fois. À appeler après tout événement pouvant
     * amener un achat à ce point : confirmation du paiement (voir
     * BookingPaymentService.confirmFromGateway) et marquage manuel d'une tranche (voir
     * BookingPaymentService.markInstallmentPaid).
     */
    public void generateIfFullyPaid(long paymentId) {
        try {
            doGenerateIfFullyPaid(paymentId);
        } catch (Exception e) {
            log.error(
                    "Échec de la génération de la facture pour le paiement {} : la confirmation du"
                            + " paiement reste acquise, la facture pourra être régénérée plus"
                            + " tard.",
                    paymentId,
                    e);
        }
    }

    private void doGenerateIfFullyPaid(long paymentId) {
        BookingPayment payment = bookingPaymentRepository.findById(paymentId).orElse(null);
        if (payment == null || payment.status() != PaymentStatus.CONFIRMED) {
            return;
        }
        List<BookingInstallment> installments =
                bookingInstallmentRepository.findByBookingPaymentIds(List.of(paymentId));
        if (!isFullyPaid(payment, installments)) {
            return;
        }
        if (bookingPaymentRepository.hasInvoiceGenerated(paymentId)) {
            return;
        }
        PurchaseDescription purchase = resolvePurchaseDescription(payment);
        if (purchase == null) {
            log.warn(
                    "Facture non générée pour le paiement {} : contexte d'achat introuvable"
                            + " (chambre/lit/offre VIP ou client supprimé entre-temps).",
                    paymentId);
            return;
        }
        String invoiceNumber = buildInvoiceNumber();
        byte[] pdf = renderPdf(payment, installments, purchase, invoiceNumber);
        String invoiceKey =
                fileStorageService.store(
                        pdf, invoiceNumber + ".pdf", "application/pdf", INVOICE_SUBDIR);
        boolean generated =
                bookingPaymentRepository.markInvoiceGenerated(paymentId, invoiceKey, invoiceNumber);
        if (!generated) {
            // Perdu la course contre un autre déclenchement concurrent (webhook + marquage manuel
            // d'une tranche, ou rejeu) : la facture qu'il a stockée fait foi, celle-ci est un
            // doublon orphelin sans conséquence fonctionnelle.
            log.info(
                    "Facture déjà générée entre-temps pour le paiement {} (course concurrente),"
                            + " doublon ignoré.",
                    paymentId);
        }
    }

    /**
     * Régénère la facture d'un achat déjà intégralement payé (POST /admin/payments/{id}/invoice
     * /regenerate, voir carte "Facture panel admin") : pour un échec de stockage lors de la 1ère
     * génération, ou une info client corrigée depuis — contourne volontairement la garde
     * d'idempotence de {@link #generateIfFullyPaid} (voir {@link
     * com.omraty.backend.repository.BookingPaymentRepository#updateInvoice}). Conserve le numéro
     * existant s'il y en a un (une facture ne change jamais de numéro une fois attribué) ; en tire
     * un nouveau sinon (ne devrait arriver que si la 1ère génération avait échoué avant même
     * l'obtention du numéro).
     *
     * <p>Contrairement à {@link #generateIfFullyPaid} (best-effort, jamais d'exception), cette
     * méthode est appelée directement par une route admin et doit remonter un échec clair.
     *
     * @throws BookingPaymentException.PaymentNotFoundException si le paiement n'existe pas.
     * @throws BookingPaymentException.InvoiceNotAvailableException si l'achat n'est pas encore
     *     intégralement payé.
     */
    public BookingPayment regenerateInvoice(long paymentId) {
        BookingPayment payment =
                bookingPaymentRepository
                        .findById(paymentId)
                        .orElseThrow(
                                () ->
                                        new BookingPaymentException.PaymentNotFoundException(
                                                "Paiement introuvable (id=" + paymentId + ")"));
        List<BookingInstallment> installments =
                bookingInstallmentRepository.findByBookingPaymentIds(List.of(paymentId));
        if (payment.status() != PaymentStatus.CONFIRMED || !isFullyPaid(payment, installments)) {
            throw new BookingPaymentException.InvoiceNotAvailableException(
                    "L'achat n'est pas encore intégralement payé (id=" + paymentId + ")");
        }
        PurchaseDescription purchase = resolvePurchaseDescription(payment);
        if (purchase == null) {
            throw new IllegalStateException(
                    "Contexte d'achat introuvable pour le paiement " + paymentId);
        }
        String invoiceNumber =
                payment.invoiceNumber() != null ? payment.invoiceNumber() : buildInvoiceNumber();
        byte[] pdf = renderPdf(payment, installments, purchase, invoiceNumber);
        String invoiceKey =
                fileStorageService.store(
                        pdf, invoiceNumber + ".pdf", "application/pdf", INVOICE_SUBDIR);
        return bookingPaymentRepository
                .updateInvoice(paymentId, invoiceKey, invoiceNumber)
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Paiement introuvable après mise à jour (id="
                                                + paymentId
                                                + ")"));
    }

    private static boolean isFullyPaid(
            BookingPayment payment, List<BookingInstallment> installments) {
        if (payment.plan() == PaymentPlan.FULL) {
            return true;
        }
        return installments.size() == 3
                && installments.stream().allMatch(installment -> installment.paidAt() != null);
    }

    /**
     * Format OMR-{année}-{nextval sur 6 chiffres} (ex. OMR-2026-000114). Le numéro vient de la
     * séquence PostgreSQL {@code invoice_number_seq} (migration V40), atomique par construction :
     * contrairement à un compteur calculé côté Java, deux factures générées en même temps ne
     * peuvent jamais obtenir le même numéro. La séquence elle-même ne se réinitialise jamais, seule
     * l'étiquette {année} change d'une facture à l'autre.
     */
    private String buildInvoiceNumber() {
        long nextVal = bookingPaymentRepository.nextInvoiceNumberSequenceValue();
        return String.format("OMR-%d-%06d", LocalDate.now().getYear(), nextVal);
    }

    private PurchaseDescription resolvePurchaseDescription(BookingPayment payment) {
        if (payment.roomId() != null) {
            return roomRepository.findByIds(List.of(payment.roomId())).stream()
                    .findFirst()
                    .map(this::describeRoom)
                    .orElse(null);
        }
        if (payment.bedId() != null) {
            return bedRepository.findByIds(List.of(payment.bedId())).stream()
                    .findFirst()
                    .flatMap(this::describeBed)
                    .orElse(null);
        }
        if (payment.vipRequestId() != null) {
            return vipRequestRepository.findByIds(List.of(payment.vipRequestId())).stream()
                    .findFirst()
                    .map(this::describeVipRequest)
                    .orElse(null);
        }
        // roomId/bedId/vipRequestId tous NULL : paiement groupé (voir migration V43,
        // BookingPaymentService.createGroupPaymentPlan) — ses chambres vivent dans
        // booking_payment_room — ou groupe de lits de l'offre spéciale (voir migration V62),
        // dans booking_payment_bed.
        // Proposition préparée par un admin (voir migration V69) : ni chambre ni lit.
        Optional<CustomOffer> customOffer = customOfferRepository.findByPaymentId(payment.id());
        if (customOffer.isPresent()) {
            String packageLabel =
                    customOffer.get().packageId() == null
                            ? null
                            : resolvePackageLabel(customOffer.get().packageId());
            return new PurchaseDescription(
                    customOffer.get().userId(),
                    customOffer.get().title(),
                    packageLabel,
                    findCustomOfferSchedule(customOffer.get()));
        }
        List<Long> groupBedIds = bookingPaymentRepository.findGroupBedIds(payment.id());
        List<Long> groupRoomIds = bookingPaymentRepository.findGroupRoomIds(payment.id());
        if (!groupBedIds.isEmpty() && !groupRoomIds.isEmpty()) {
            return describeFamilyGroup(groupRoomIds, groupBedIds);
        }
        if (!groupBedIds.isEmpty()) {
            return describeGroupBeds(groupBedIds);
        }
        return describeGroupRooms(payment.id());
    }

    /** Échéancier de la proposition si elle est une tranche d'un paiement en plusieurs fois. */
    private CustomOfferSchedule findCustomOfferSchedule(CustomOffer offer) {
        Optional<CustomOfferInstallment> installment =
                customOfferInstallmentRepository.findByCustomOfferId(offer.id());
        if (installment.isEmpty()) {
            return null;
        }
        List<CustomOfferInstallment> plan =
                customOfferInstallmentRepository.findByRootOfferId(installment.get().rootOfferId());
        Map<Long, CustomOffer> offers = new HashMap<>();
        for (CustomOfferInstallment item : plan) {
            if (item.customOfferId() != null) {
                customOfferRepository
                        .findById(item.customOfferId())
                        .ifPresent(found -> offers.put(found.id(), found));
            }
        }
        return CustomOfferSchedule.build(installment.get().rootOfferId(), plan, offers);
    }

    /**
     * Composition d'une famille (voir RoomService.reserveOfferFamily) : chambres entières et lits
     * sur le même paiement.
     */
    private PurchaseDescription describeFamilyGroup(List<Long> roomIds, List<Long> bedIds) {
        List<Room> rooms = roomRepository.findByIds(roomIds);
        if (rooms.isEmpty()) {
            return describeGroupBeds(bedIds);
        }
        String roomsSummary =
                rooms.stream()
                        .map(room -> room.totalCapacity() + " places")
                        .collect(Collectors.joining(", "));
        String label =
                "Réservation famille ("
                        + rooms.size()
                        + " chambre(s) : "
                        + roomsSummary
                        + " + "
                        + bedIds.size()
                        + " lit(s) en chambre de 5)";
        return new PurchaseDescription(
                rooms.get(0).userId(), label, resolvePackageLabel(rooms.get(0).packageId()));
    }

    private PurchaseDescription describeGroupBeds(List<Long> bedIds) {
        List<Bed> beds = bedRepository.findByIds(bedIds);
        if (beds.isEmpty()) {
            return null;
        }
        Optional<Room> room =
                roomRepository.findByIds(List.of(beds.get(0).roomId())).stream().findFirst();
        String label = "Réservation de " + beds.size() + " lits (chambres 5 places)";
        return new PurchaseDescription(
                beds.get(0).userId(),
                label,
                room.map(r -> resolvePackageLabel(r.packageId())).orElse(null));
    }

    private PurchaseDescription describeGroupRooms(long paymentId) {
        List<Long> roomIds = bookingPaymentRepository.findGroupRoomIds(paymentId);
        List<Room> rooms = roomRepository.findByIds(roomIds);
        if (rooms.isEmpty()) {
            return null;
        }
        String roomsSummary =
                rooms.stream()
                        .map(room -> room.totalCapacity() + " places")
                        .collect(Collectors.joining(", "));
        String label = "Achat groupé (" + rooms.size() + " chambres : " + roomsSummary + ")";
        return new PurchaseDescription(
                rooms.get(0).userId(), label, resolvePackageLabel(rooms.get(0).packageId()));
    }

    private PurchaseDescription describeRoom(Room room) {
        // Type 1 : chambre privée de l'offre (voir migration V63).
        String roomLabel =
                room.totalCapacity() == 1
                        ? "Achat chambre privée (1 personne)"
                        : "Achat chambre " + room.totalCapacity() + " places";
        return new PurchaseDescription(
                room.userId(), roomLabel, resolvePackageLabel(room.packageId()));
    }

    private Optional<PurchaseDescription> describeBed(Bed bed) {
        return roomRepository.findByIds(List.of(bed.roomId())).stream()
                .findFirst()
                .map(
                        room ->
                                new PurchaseDescription(
                                        bed.userId(),
                                        "Réservation lit n°"
                                                + bed.number()
                                                + " (chambre "
                                                + room.totalCapacity()
                                                + " places)",
                                        resolvePackageLabel(room.packageId())));
    }

    private PurchaseDescription describeVipRequest(VipRequest vipRequest) {
        String label =
                "Offre VIP — vol " + vipRequest.airline() + ", " + vipRequest.seats() + " place(s)";
        return new PurchaseDescription(
                vipRequest.userId(), label, resolvePackageLabel(vipRequest.packageId()));
    }

    private String resolvePackageLabel(long packageId) {
        return packageRepository
                .findById(packageId)
                .map(OmraPackage::label)
                .orElse("Package #" + packageId);
    }

    private byte[] renderPdf(
            BookingPayment payment,
            List<BookingInstallment> installments,
            PurchaseDescription purchase,
            String invoiceNumber) {
        String phone = authRepository.findById(purchase.userId()).map(User::phone).orElse("—");
        String html = buildHtml(payment, installments, purchase, invoiceNumber, phone);
        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            builder.useFont(
                    () -> InvoiceService.class.getResourceAsStream(TERMS_FONT_RESOURCE),
                    TERMS_FONT_FAMILY);
            builder.useUnicodeBidiSplitter(new ICUBidiSplitter.ICUBidiSplitterFactory());
            builder.useUnicodeBidiReorderer(new ICUBidiReorderer());
            builder.withHtmlContent(html, null);
            builder.toStream(os);
            builder.run();
            return os.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Échec du rendu PDF de la facture", e);
        }
    }

    private String buildHtml(
            BookingPayment payment,
            List<BookingInstallment> installments,
            PurchaseDescription purchase,
            String invoiceNumber,
            String phone) {
        StringBuilder html = new StringBuilder();
        html.append("<html><head><style>")
                .append(
                        "@page { size: 218mm 339mm; margin: 0; }"
                                + " body { margin: 0; font-family: Helvetica, Arial, sans-serif;"
                                + " font-size: 11pt; color: #2b2b2b;"
                                + " background-image: url('data:image/png;base64,")
                .append(letterheadBase64)
                .append(
                        "'); background-size: 100% 100%; background-repeat: no-repeat; }"
                                + " .content { padding: 55mm 15mm 40mm 15mm; }"
                                + " h1 { font-size: 16pt; margin: 0 0 4mm 0; }"
                                + " .meta { margin-bottom: 6mm; }"
                                + " table { width: 100%; border-collapse: collapse; margin-bottom:"
                                + " 6mm; }"
                                + " th, td { border: 1px solid #999; padding: 2mm 3mm; text-align:"
                                + " left; font-size: 10pt; }"
                                + " th { background-color: rgba(255,255,255,0.6); }"
                                + " .totals td { border: none; padding: 1mm 3mm; }"
                                + " .totals .label { text-align: right; font-weight: bold; }"
                                + " .terms { margin-top: 4mm; font-size: 8.5pt; }"
                                + " .terms h2 { font-size: 11pt; margin: 0 0 2mm 0; }"
                                + " .terms .term { margin: 0 0 1mm 0; }"
                                + " .terms .rtl { direction: rtl; text-align: right; font-family: "
                                + TERMS_FONT_FAMILY
                                + "; font-size: 10pt; }"
                                + " .line-ar { direction: rtl; text-align: right; font-family: "
                                + TERMS_FONT_FAMILY
                                + "; font-size: 11pt; }")
                .append("</style></head><body><div class=\"content\">");

        html.append("<h1>Facture ").append(escape(invoiceNumber)).append("</h1>");
        html.append("<div class=\"meta\">");
        html.append("Date : ").append(LocalDate.now().format(DATE_FORMAT)).append("<br/>");
        html.append("Client : ").append(escape(phone));
        html.append("</div>");

        html.append("<table><tr><th>Description</th><th>Montant</th></tr>");
        // Type d'achat puis package, chacun sur sa ligne : mêlés sur une seule ligne, le français
        // et l'arabe s'entrecroisaient et devenaient illisibles.
        html.append("<tr><td>");
        appendDescriptionLine(html, purchase.description());
        if (purchase.packageLabel() != null && !purchase.packageLabel().isBlank()) {
            appendDescriptionLine(html, purchase.packageLabel());
        }
        html.append("</td><td>")
                .append(formatAmount(payment.totalAmount()))
                .append("</td></tr></table>");

        CustomOfferSchedule schedule = purchase.schedule();
        html.append("<table class=\"totals\">");
        html.append("<tr><td class=\"label\">Total</td><td>")
                .append(
                        formatAmount(
                                schedule == null ? payment.totalAmount() : schedule.totalAmount()))
                .append("</td></tr>");
        html.append("<tr><td class=\"label\">Payé</td><td>")
                .append(
                        formatAmount(
                                schedule == null ? payment.totalAmount() : schedule.paidAmount()))
                .append("</td></tr>");
        html.append("<tr><td class=\"label\">Restant</td><td>")
                .append(
                        formatAmount(
                                schedule == null ? BigDecimal.ZERO : schedule.remainingAmount()))
                .append("</td></tr>");
        html.append("</table>");

        if (schedule != null) {
            appendCustomOfferSchedule(html, schedule);
        }

        if (payment.plan() == PaymentPlan.INSTALLMENTS) {
            html.append(
                    "<table><tr><th>Tranche</th><th>Montant</th><th>Échéance</th><th>Payée"
                            + " le</th></tr>");
            for (BookingInstallment installment : installments) {
                html.append("<tr><td>")
                        .append(installment.sequence())
                        .append("</td><td>")
                        .append(formatAmount(installment.amount()))
                        .append("</td><td>")
                        .append(installment.dueDate().format(DATE_FORMAT))
                        .append("</td><td>")
                        .append(formatPaidAt(installment.paidAt()))
                        .append("</td></tr>");
            }
            html.append("</table>");
        }

        appendAcceptedTerms(html, payment);

        html.append("</div></body></html>");
        return html.toString();
    }

    /** Tranches d'une proposition payée en plusieurs fois, avec l'état de chacune. */
    private static void appendCustomOfferSchedule(
            StringBuilder html, CustomOfferSchedule schedule) {
        html.append(
                "<table><tr><th>Tranche</th><th>Montant</th><th>Date limite</th><th>État</th></tr>");
        for (CustomOfferSchedule.Item item : schedule.items()) {
            html.append("<tr><td>")
                    .append(item.sequence())
                    .append("/")
                    .append(schedule.count())
                    .append("</td><td>")
                    .append(formatAmount(item.amount()))
                    .append("</td><td>")
                    .append(
                            item.expiresAt() == null
                                    ? "—"
                                    : item.expiresAt().toLocalDate().format(DATE_FORMAT))
                    .append("</td><td>")
                    .append(scheduleStateLabel(item))
                    .append("</td></tr>");
        }
        html.append("</table>");
    }

    private static String scheduleStateLabel(CustomOfferSchedule.Item item) {
        return switch (item.state()) {
            case PAID -> "Payée";
            case PENDING -> "À payer";
            case SCHEDULED -> item.sendAt() == null
                    ? "À venir"
                    : "À venir (le " + item.sendAt().toLocalDate().format(DATE_FORMAT) + ")";
            case EXPIRED -> "Expirée";
            case CANCELLED -> "Annulée";
        };
    }

    /**
     * Conditions acceptées par le client à la réservation, en fin de facture : la copie figée
     * enregistrée à ce moment-là (booking_payment.accepted_terms_snapshot, migration V55), jamais
     * les conditions actuelles. Rien pour un achat sans copie (antérieur à V55, VIP) ou si elle est
     * illisible — la facture reste générée.
     */
    private static void appendAcceptedTerms(StringBuilder html, BookingPayment payment) {
        List<BookingTermItemResponse> terms = parseAcceptedTerms(payment.acceptedTermsSnapshot());
        if (terms.isEmpty()) {
            return;
        }
        html.append("<div class=\"terms\"><h2>Conditions acceptées</h2>");
        if (payment.acceptedTermsAt() != null) {
            html.append("<p>Acceptées le ")
                    .append(payment.acceptedTermsAt().toLocalDate().format(DATE_FORMAT));
            if (payment.acceptedTermsVersion() != null) {
                html.append(" (version ")
                        .append(escape(payment.acceptedTermsVersion()))
                        .append(")");
            }
            html.append("</p>");
        }
        // Numérotation écrite dans le texte plutôt qu'une liste <ol> : le moteur PDF place les
        // numéros d'une liste à gauche même en arabe ; dans un paragraphe dir="rtl", le numéro en
        // tête de texte reste bien à droite.
        boolean rtl = terms.stream().anyMatch(term -> containsArabic(term.text()));
        html.append(rtl ? "<div class=\"rtl\" dir=\"rtl\">" : "<div>");
        for (int i = 0; i < terms.size(); i++) {
            html.append("<p class=\"term\">")
                    .append(i + 1)
                    .append(". ")
                    .append(escape(terms.get(i).text()))
                    .append("</p>");
        }
        html.append("</div></div>");
    }

    private static List<BookingTermItemResponse> parseAcceptedTerms(String snapshotJson) {
        if (snapshotJson == null || snapshotJson.isBlank()) {
            return List.of();
        }
        try {
            return OBJECT_MAPPER.readValue(
                    snapshotJson, new TypeReference<List<BookingTermItemResponse>>() {});
        } catch (JsonProcessingException e) {
            log.error("Conditions acceptées illisibles : facture générée sans elles", e);
            return List.of();
        }
    }

    /**
     * Une ligne de la description. Helvetica n'a pas de lettres arabes (rendues en « # ») : une
     * ligne en arabe passe en Amiri, de droite à gauche.
     */
    private static void appendDescriptionLine(StringBuilder html, String text) {
        html.append(containsArabic(text) ? "<div class=\"line-ar\" dir=\"rtl\">" : "<div>")
                .append(escape(text))
                .append("</div>");
    }

    private static boolean containsArabic(String text) {
        return text != null
                && text.codePoints()
                        .anyMatch(
                                codePoint ->
                                        Character.UnicodeScript.of(codePoint)
                                                == Character.UnicodeScript.ARABIC);
    }

    private static String formatAmount(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP) + " " + CURRENCY;
    }

    private static String formatPaidAt(LocalDateTime paidAt) {
        return paidAt == null ? "—" : paidAt.toLocalDate().format(DATE_FORMAT);
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    /**
     * Type d'achat (description) et libellé du package, null si aucun package. schedule :
     * échéancier d'une proposition payée en plusieurs tranches, null sinon.
     */
    private record PurchaseDescription(
            UUID userId, String description, String packageLabel, CustomOfferSchedule schedule) {

        PurchaseDescription(UUID userId, String description, String packageLabel) {
            this(userId, description, packageLabel, null);
        }
    }
}
