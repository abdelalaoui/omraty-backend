package com.omraty.backend.controller;

import com.omraty.backend.dto.request.OpenRoomRequest;
import com.omraty.backend.dto.request.PurchaseRoomGroupRequest;
import com.omraty.backend.dto.request.PurchaseRoomRequest;
import com.omraty.backend.dto.request.ReserveBedRequest;
import com.omraty.backend.dto.request.ReserveOfferBedRequest;
import com.omraty.backend.dto.request.ReserveOfferFamilyRequest;
import com.omraty.backend.dto.request.ReserveOfferPrivateRoomRequest;
import com.omraty.backend.dto.request.RoomGroupItemRequest;
import com.omraty.backend.dto.response.PaymentResponse;
import com.omraty.backend.dto.response.PurchaseResponse;
import com.omraty.backend.dto.response.RoomBedsResponse;
import com.omraty.backend.entities.BookingPayment;
import com.omraty.backend.mapper.PurchaseMapper;
import com.omraty.backend.mapper.RoomMapper;
import com.omraty.backend.service.BookingPaymentService;
import com.omraty.backend.service.RoomService;
import com.omraty.backend.service.RoomService.FamilyItem;
import com.omraty.backend.service.RoomService.RoomGroupItem;
import com.omraty.backend.service.RoomWithBeds;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Réservation des chambres/lits d'un package (voir RoomService). Accessible à tout utilisateur
 * authentifié (voir SecurityConfig) : c'est le pèlerin lui-même qui réserve/achète, pas un admin.
 * Pas de préfixe @RequestMapping sur la classe (comme VipRequestController) : GET
 * /users/me/purchases vit sous /users, à côté de /rooms/**.
 *
 * <p>Pour le type 5 (lits), il n'y a volontairement pas de POST /beds/{id}/reserve : le client ne
 * peut pas connaître à l'avance l'id d'un lit libre avant qu'une chambre ouverte n'existe (voir GET
 * ci-dessous, qui peut renvoyer une liste vide). C'est le serveur qui choisit le lit et, au besoin,
 * ouvre lui-même une nouvelle chambre — voir RoomService.reserveBed.
 *
 * <p>POST /{type}/open (type 5 uniquement) ouvre une chambre partagée sans réserver de lit, pour
 * les cas où le client veut afficher/préparer la chambre avant qu'un lit ne soit choisi — voir
 * RoomService.openSharedRoom. Idempotent : rejouer l'appel sur une chambre déjà ouverte ne fait
 * rien de plus.
 */
@RestController
public class RoomController {

    private final RoomService roomService;
    private final BookingPaymentService bookingPaymentService;

    public RoomController(RoomService roomService, BookingPaymentService bookingPaymentService) {
        this.roomService = roomService;
        this.bookingPaymentService = bookingPaymentService;
    }

    @GetMapping("/rooms/{type}/beds")
    public ResponseEntity<List<RoomBedsResponse>> getBeds(
            @PathVariable int type,
            @RequestParam long packageId,
            // Offre : chambres de l'option d'hôtels choisie (voir migration V75). Absent : hors
            // option.
            @RequestParam(required = false) Long hotelOptionId) {
        return ResponseEntity.ok(
                RoomMapper.toBedsResponseList(
                        roomService.getRoomsWithBeds(type, packageId, hotelOptionId)));
    }

    /**
     * Ouvre une chambre partagée sans réserver de lit (type 5 uniquement) : idempotent, si une
     * chambre ouverte existe déjà pour ce package elle est simplement renvoyée telle quelle.
     */
    @PostMapping("/rooms/{type}/open")
    public ResponseEntity<RoomBedsResponse> openSharedRoom(
            @PathVariable int type, @Valid @RequestBody OpenRoomRequest request) {
        RoomWithBeds roomWithBeds =
                roomService.openSharedRoom(type, request.packageId(), request.hotelOptionId());
        return ResponseEntity.ok(RoomMapper.toBedsResponse(roomWithBeds));
    }

    /**
     * La réservation du lit est immédiate, mais la réponse ne confirme pas le paiement : elle
     * renvoie le code à afficher au client et sa date d'expiration (voir PaymentResponse,
     * BookingPaymentService.createPaymentPlan).
     */
    @PostMapping("/rooms/{type}/beds/reserve")
    public ResponseEntity<PaymentResponse> reserveBed(
            @AuthenticationPrincipal UUID userId,
            @PathVariable int type,
            @Valid @RequestBody ReserveBedRequest request,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false)
                    String acceptLanguage) {
        BookingPayment payment =
                roomService.reserveBed(
                        type,
                        request.packageId(),
                        userId,
                        request.plan(),
                        request.paymentMethod(),
                        request.acceptedTermsVersion(),
                        request.acceptedTermIds(),
                        acceptLanguage);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(bookingPaymentService.toCreationResponse(payment, acceptLanguage));
    }

    /**
     * Réserve un lit (chambre de 5) au prix de l'offre spéciale en cours (voir
     * RoomService.reserveOfferBed) — toujours en paiement complet, jamais en tranches. Distinct de
     * POST /rooms/5/beds/reserve (prix catalogue, plan au choix du client). bedCount > 1 :
     * plusieurs lits pour un seul paiement (voir RoomService.reserveOfferBeds).
     */
    @PostMapping("/rooms/offer/beds/reserve")
    public ResponseEntity<PaymentResponse> reserveOfferBed(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody ReserveOfferBedRequest request,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false)
                    String acceptLanguage) {
        BookingPayment payment =
                request.bedCount() != null && request.bedCount() > 1
                        ? roomService.reserveOfferBeds(
                                request.packageId(),
                                userId,
                                request.bedCount(),
                                request.paymentMethod(),
                                request.acceptedTermsVersion(),
                                request.acceptedTermIds(),
                                acceptLanguage,
                                request.formulaId(),
                                request.hotelOptionId())
                        : roomService.reserveOfferBed(
                                request.packageId(),
                                userId,
                                request.paymentMethod(),
                                request.acceptedTermsVersion(),
                                request.acceptedTermIds(),
                                acceptLanguage,
                                request.formulaId(),
                                request.hotelOptionId());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(bookingPaymentService.toCreationResponse(payment, acceptLanguage));
    }

    /**
     * Achète la chambre privée d'1 place au prix de l'offre spéciale (voir
     * RoomService.reserveOfferPrivateRoom, migration V63) — toujours en paiement complet.
     */
    @PostMapping("/rooms/offer/private-room/reserve")
    public ResponseEntity<PaymentResponse> reserveOfferPrivateRoom(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody ReserveOfferPrivateRoomRequest request,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false)
                    String acceptLanguage) {
        BookingPayment payment =
                roomService.reserveOfferPrivateRoom(
                        request.packageId(),
                        userId,
                        request.paymentMethod(),
                        request.acceptedTermsVersion(),
                        request.acceptedTermIds(),
                        acceptLanguage,
                        request.formulaId(),
                        request.hotelOptionId());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(bookingPaymentService.toCreationResponse(payment, acceptLanguage));
    }

    /**
     * Réserve la composition choisie par une famille (chambres entières et lits de l'offre) avec un
     * seul paiement complet (voir RoomService.reserveOfferFamily). Multipart : la réservation en
     * JSON (partie « reservation ») et les membres de la famille (NNI + photo).
     */
    @PostMapping(
            value = "/rooms/offer/family/reserve",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PaymentResponse> reserveOfferFamily(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestPart("reservation") ReserveOfferFamilyRequest request,
            // Un champ « nni » et un champ « photo » par membre (hors l'utilisateur), dans le
            // même ordre ; absents pour une famille sans autre membre enregistré.
            @RequestParam(value = "nni", required = false) List<String> memberNnis,
            @RequestParam(value = "photo", required = false) List<MultipartFile> memberPhotos,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false)
                    String acceptLanguage) {
        BookingPayment payment =
                roomService.reserveOfferFamily(
                        request.packageId(),
                        userId,
                        request.items().stream()
                                .map(item -> new FamilyItem(item.formulaId(), item.quantity()))
                                .toList(),
                        memberNnis,
                        memberPhotos,
                        !Boolean.FALSE.equals(request.includesOwner()),
                        request.paymentMethod(),
                        request.acceptedTermsVersion(),
                        request.acceptedTermIds(),
                        acceptLanguage,
                        request.hotelOptionId());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(bookingPaymentService.toCreationResponse(payment, acceptLanguage));
    }

    /**
     * L'achat de la chambre est immédiat, mais la réponse ne confirme pas le paiement : elle
     * renvoie le code à afficher au client et sa date d'expiration (voir PaymentResponse,
     * BookingPaymentService.createPaymentPlan).
     */
    @PostMapping("/rooms/{type}/purchase")
    public ResponseEntity<PaymentResponse> purchaseRoom(
            @AuthenticationPrincipal UUID userId,
            @PathVariable int type,
            @Valid @RequestBody PurchaseRoomRequest request,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false)
                    String acceptLanguage) {
        BookingPayment payment =
                roomService.purchaseRoom(
                        type,
                        request.packageId(),
                        userId,
                        request.plan(),
                        request.paymentMethod(),
                        request.acceptedTermsVersion(),
                        request.acceptedTermIds(),
                        acceptLanguage);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(bookingPaymentService.toCreationResponse(payment, acceptLanguage));
    }

    /**
     * Achat de plusieurs chambres en un seul paiement (voir RoomService.purchaseRoomGroup,
     * migration V43) — parcours famille/groupe, où le type/nombre de chambres nécessaires a déjà
     * été choisi avant d'arriver ici (voir ReservationTypeScreen côté app). La réponse a exactement
     * la même forme que POST /rooms/{type}/purchase : le reste du parcours de paiement (choix du
     * moyen de paiement, suivi du statut) n'a pas besoin de savoir qu'il s'agit d'un achat groupé.
     */
    @PostMapping("/rooms/group/purchase")
    public ResponseEntity<PaymentResponse> purchaseRoomGroup(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody PurchaseRoomGroupRequest request,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false)
                    String acceptLanguage) {
        List<RoomGroupItem> items =
                request.items().stream()
                        .map(
                                (RoomGroupItemRequest item) ->
                                        new RoomGroupItem(item.type(), item.quantity()))
                        .toList();
        BookingPayment payment =
                roomService.purchaseRoomGroup(
                        items,
                        request.packageId(),
                        userId,
                        request.plan(),
                        request.paymentMethod(),
                        request.acceptedTermsVersion(),
                        request.acceptedTermIds(),
                        acceptLanguage);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(bookingPaymentService.toCreationResponse(payment, acceptLanguage));
    }

    /** Chambres achetées et lits réservés par l'utilisateur connecté, les plus récents d'abord. */
    @GetMapping("/users/me/purchases")
    public ResponseEntity<List<PurchaseResponse>> getMyPurchases(
            @AuthenticationPrincipal UUID userId) {
        return ResponseEntity.ok(
                PurchaseMapper.toResponseList(roomService.getPurchasesForUser(userId)));
    }
}
