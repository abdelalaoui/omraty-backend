package com.omraty.backend.service;

import com.omraty.backend.entities.Hotel;
import com.omraty.backend.entities.HotelOption;
import com.omraty.backend.entities.OfferFormula;
import com.omraty.backend.entities.PromoPackage;
import com.omraty.backend.entities.enums.HotelCity;
import com.omraty.backend.exception.HotelOptionException;
import com.omraty.backend.repository.HotelOptionRepository;
import com.omraty.backend.repository.HotelRepository;
import com.omraty.backend.repository.OfferFormulaRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Options d'hôtels des départs de l'offre (voir migration V73) : le client choisit, entre les
 * conditions et « خدماتنا », un couple hôtel Médine + hôtel La Mecque. Le supplément de l'option
 * est ajouté par personne au prix des cartes de l'offre (voir RoomService, réservations de
 * l'offre), et l'option choisie est enregistrée avec la réservation.
 *
 * <p>Compatibilité : une réservation sans option (app antérieures à l'écran des hôtels, ou départ
 * sans option) reste acceptée, sans supplément.
 */
@Service
public class HotelOptionService {

    /** Taille de la chambre partagée : sa carte est au prix d'un lit (une personne). */
    private static final int SHARED_ROOM_CAPACITY = 5;

    /** Option résolue pour une réservation, avec ses deux hôtels. */
    public record ResolvedHotelOption(HotelOption option, Hotel medinaHotel, Hotel meccaHotel) {}

    /** Option affichée dans l'app : ses hôtels et son prix « à partir de » par personne. */
    public record HotelOptionView(
            HotelOption option, Hotel medinaHotel, Hotel meccaHotel, BigDecimal startingPrice) {}

    private final HotelOptionRepository hotelOptionRepository;
    private final HotelRepository hotelRepository;
    private final OfferFormulaRepository offerFormulaRepository;
    private final PromoPackageService promoPackageService;

    public HotelOptionService(
            HotelOptionRepository hotelOptionRepository,
            HotelRepository hotelRepository,
            OfferFormulaRepository offerFormulaRepository,
            PromoPackageService promoPackageService) {
        this.hotelOptionRepository = hotelOptionRepository;
        this.hotelRepository = hotelRepository;
        this.offerFormulaRepository = offerFormulaRepository;
        this.promoPackageService = promoPackageService;
    }

    /**
     * Personnes couvertes par le prix d'une carte : un lit pour la chambre partagée de 5, la
     * chambre entière (sa capacité) pour les chambres de 1/2/3 places (voir migration V66).
     */
    public static int personsFor(int capacity) {
        return capacity == SHARED_ROOM_CAPACITY ? 1 : capacity;
    }

    /** Supplément total de l'option pour persons personnes (zéro sans option). */
    public static BigDecimal supplementFor(Optional<ResolvedHotelOption> hotel, int persons) {
        return hotel.map(
                        resolved ->
                                resolved.option()
                                        .supplement()
                                        .multiply(BigDecimal.valueOf(persons)))
                .orElse(BigDecimal.ZERO);
    }

    /**
     * Options actives d'un départ pour l'écran des hôtels de l'app, avec leur prix « à partir de »
     * : la carte la moins chère du départ ramenée à une personne, plus le supplément. Les options
     * dont un hôtel a disparu sont ignorées.
     */
    public List<HotelOptionView> getOptionsForPackage(long packageId) {
        BigDecimal cheapestPerPerson = cheapestPricePerPerson(packageId);
        List<HotelOptionView> views = new ArrayList<>();
        for (HotelOption option : hotelOptionRepository.findEnabledByPackage(packageId)) {
            Optional<Hotel> medina = hotelRepository.findById(option.medinaHotelId());
            Optional<Hotel> mecca = hotelRepository.findById(option.meccaHotelId());
            if (medina.isEmpty() || mecca.isEmpty()) {
                continue;
            }
            views.add(
                    new HotelOptionView(
                            option,
                            medina.get(),
                            mecca.get(),
                            cheapestPerPerson == null
                                    ? null
                                    : cheapestPerPerson.add(option.supplement())));
        }
        return views;
    }

    private BigDecimal cheapestPricePerPerson(long packageId) {
        Map<Long, BigDecimal> prices = offerFormulaRepository.findPricesByPackage(packageId);
        BigDecimal cheapest = null;
        for (OfferFormula formula : offerFormulaRepository.findAll()) {
            BigDecimal price = prices.get(formula.id());
            if (!formula.visible() || formula.capacity() == null || price == null) {
                continue;
            }
            BigDecimal perPerson =
                    price.divide(
                            BigDecimal.valueOf(personsFor(formula.capacity())),
                            0,
                            RoundingMode.HALF_UP);
            if (cheapest == null || perPerson.compareTo(cheapest) < 0) {
                cheapest = perPerson;
            }
        }
        return cheapest;
    }

    /**
     * Option choisie pour une réservation du départ packageId. Vide si aucune option n'est envoyée
     * (app antérieures, départ sans option).
     *
     * @throws HotelOptionException.InvalidHotelOptionRequestException si l'option n'existe pas,
     *     n'appartient pas à ce départ ou est désactivée.
     */
    public Optional<ResolvedHotelOption> resolveForBooking(long packageId, Long hotelOptionId) {
        if (hotelOptionId == null) {
            return Optional.empty();
        }
        HotelOption option =
                hotelOptionRepository
                        .findById(hotelOptionId)
                        .filter(HotelOption::enabled)
                        .filter(candidate -> candidate.packageId() == packageId)
                        .orElseThrow(
                                () ->
                                        new HotelOptionException.InvalidHotelOptionRequestException(
                                                "Cette option d'hôtels n'est pas proposée pour ce"
                                                        + " départ"));
        Hotel medina = requireHotel(option.medinaHotelId(), HotelCity.MEDINA);
        Hotel mecca = requireHotel(option.meccaHotelId(), HotelCity.MECCA);
        return Optional.of(new ResolvedHotelOption(option, medina, mecca));
    }

    /** Enregistre l'option choisie avec la réservation (rien sans option). */
    public void attachToPayment(
            long bookingPaymentId, Optional<ResolvedHotelOption> hotel, int persons) {
        hotel.ifPresent(
                resolved ->
                        hotelOptionRepository.insertBookingHotelOption(
                                bookingPaymentId,
                                resolved.option().id(),
                                resolved.medinaHotel().name(),
                                resolved.meccaHotel().name(),
                                resolved.option().supplement(),
                                persons));
    }

    /** Hôtels choisis par réservation, indexés par id de paiement (liste admin). */
    public Map<Long, String> getBookingHotelLabels() {
        return hotelOptionRepository.findBookingHotelLabels();
    }

    // --- Administration ---

    public List<HotelOption> getAllOptions() {
        return hotelOptionRepository.findAll();
    }

    public HotelOption createOption(
            Long packageId,
            Long medinaHotelId,
            Long meccaHotelId,
            BigDecimal supplement,
            Boolean enabled,
            Integer displayOrder) {
        if (packageId == null || medinaHotelId == null || meccaHotelId == null) {
            throw new HotelOptionException.InvalidHotelOptionRequestException(
                    "Le départ et les deux hôtels sont requis");
        }
        validate(packageId, medinaHotelId, meccaHotelId, supplement, displayOrder);
        return hotelOptionRepository.insert(
                packageId,
                medinaHotelId,
                meccaHotelId,
                supplement != null ? supplement : BigDecimal.ZERO,
                !Boolean.FALSE.equals(enabled),
                displayOrder != null ? displayOrder : 0);
    }

    /** Mise à jour partielle : seuls les champs fournis (non null) sont modifiés. */
    public HotelOption updateOption(
            long id,
            Long packageId,
            Long medinaHotelId,
            Long meccaHotelId,
            BigDecimal supplement,
            Boolean enabled,
            Integer displayOrder) {
        validate(packageId, medinaHotelId, meccaHotelId, supplement, displayOrder);
        return hotelOptionRepository
                .update(
                        id,
                        packageId,
                        medinaHotelId,
                        meccaHotelId,
                        supplement,
                        enabled,
                        displayOrder)
                .orElseThrow(() -> notFound(id));
    }

    public void deleteOption(long id) {
        if (!hotelOptionRepository.deleteById(id)) {
            throw notFound(id);
        }
    }

    private void validate(
            Long packageId,
            Long medinaHotelId,
            Long meccaHotelId,
            BigDecimal supplement,
            Integer displayOrder) {
        if (packageId != null
                && promoPackageService.getAllPromoPackages().stream()
                        .map(PromoPackage::packageId)
                        .noneMatch(id -> id == packageId)) {
            throw new HotelOptionException.InvalidHotelOptionRequestException(
                    "Ce départ n'est pas proposé dans l'offre (packageId=" + packageId + ")");
        }
        if (medinaHotelId != null) {
            requireHotel(medinaHotelId, HotelCity.MEDINA);
        }
        if (meccaHotelId != null) {
            requireHotel(meccaHotelId, HotelCity.MECCA);
        }
        if (supplement != null && supplement.signum() < 0) {
            throw new HotelOptionException.InvalidHotelOptionRequestException(
                    "Le supplément ne peut pas être négatif");
        }
        if (displayOrder != null && displayOrder < 0) {
            throw new HotelOptionException.InvalidHotelOptionRequestException(
                    "L'ordre d'affichage ne peut pas être négatif");
        }
    }

    private Hotel requireHotel(long hotelId, HotelCity city) {
        Hotel hotel =
                hotelRepository
                        .findById(hotelId)
                        .orElseThrow(
                                () ->
                                        new HotelOptionException.InvalidHotelOptionRequestException(
                                                "Hôtel introuvable (id=" + hotelId + ")"));
        if (hotel.city() != city) {
            throw new HotelOptionException.InvalidHotelOptionRequestException(
                    "L'hôtel "
                            + hotel.name()
                            + " n'est pas à "
                            + (city == HotelCity.MEDINA ? "Médine" : "La Mecque"));
        }
        return hotel;
    }

    private static HotelOptionException.HotelOptionNotFoundException notFound(long id) {
        return new HotelOptionException.HotelOptionNotFoundException(
                "Option d'hôtels introuvable (id=" + id + ")");
    }
}
