package com.autopilot.obd.newvehicle

import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.Answer
import com.autopilot.obd.ui.i18n.Lang

enum class VehicleKind(val label: String) { CAR("Car"), BIKE("Two-wheeler") }

enum class NewFuel(val label: String) {
    PETROL("Petrol"), DIESEL("Diesel"), CNG("CNG"), HYBRID("Hybrid"), ELECTRIC("Electric");

    companion object {
        /** The driver starts the engine, and it runs until switched off. A hybrid decides that by itself. */
        val OWN_START get() = setOf(PETROL, DIESEL, CNG)

        fun forKind(kind: VehicleKind) = if (kind == VehicleKind.CAR) entries.toList() else listOf(PETROL, CNG, ELECTRIC)
    }
}

/** Equipment that only some variants have. Checks for it stay hidden until it is ticked. */
enum class Feature(val label: String, val bikes: Boolean = false) {
    SUNROOF("Sunroof"),
    ADAS("Driver assistance (ADAS)"),
    CAMERA_360("360° camera"),
    CONNECTED("Connected app (eSIM)", bikes = true),
    WIRELESS("Wireless charger"),
    HUD("Head-up display");

    companion object {
        fun forKind(kind: VehicleKind) = entries.filter { kind == VehicleKind.CAR || it.bikes }
    }
}

enum class Visit(val label: String) { FIRST("Before registration"), DELIVERY("Delivery day") }

/**
 * The parts of a visit, in walking order: once around the outside, then inside, under the bonnet, and the drive.
 * The engine stays off until the engine test in [SCAN], or else until [DRIVE], because a cold engine hides the least.
 */
enum class Zone(val visit: Visit, private val carLabel: String, private val bikeLabel: String, private val carHint: String, private val bikeHint: String = carHint) {
    BEFORE(Visit.FIRST, "Before you go", "Before you go", "Do this from home. These points prepare the visit and do not change the result."),
    IDENTITY(Visit.FIRST, "Numbers and age", "Numbers and age", "Make sure this is the exact vehicle on your papers, new and unused. Do this before anything else."),
    FRONT(Visit.FIRST, "Front", "Front", "Stand in front in daylight, with the car washed and dry. Start here and walk around it once.", "Stand in front in daylight, with the vehicle washed and dry. Start here and walk around it once."),
    RIGHT(Visit.FIRST, "Right side", "Right side", "Walk along the driver's side, from the front wheel to the rear wheel.", "Walk along the right side, from front to back."),
    REAR(Visit.FIRST, "Rear", "Rear", "Look at the back, then open the boot and lift its floor.", "Look at the back, wheel and lamps."),
    LEFT(Visit.FIRST, "Left side", "Left side", "Walk back to the front along the passenger side.", "Walk back to the front along the left side."),
    CABIN(Visit.FIRST, "Cabin", "Seat and controls", "Sit inside with the ignition on and the engine off. Press every switch once.", "Ignition on, engine off. Press every switch once."),
    ENGINE(Visit.FIRST, "Under the bonnet", "Engine and fluids", "Do this while everything is cold and before anyone starts the car.", "Do this while everything is cold and before anyone starts it."),
    SCAN(Visit.FIRST, "OBD engine test", "OBD engine test", "Here the app tests, not you. It reads the car's computer through an OBD adapter and measures the engine. Go from top to bottom, and begin with a cold engine. No adapter? Skip this step."),
    DRIVE(Visit.FIRST, "Start and drive", "Start and ride", "The dealer must arrange a legal drive: a trade plate with insurance, or its own yard. Otherwise move slowly in the yard.", "The dealer must arrange a legal ride: a trade plate with insurance, or its own yard. Wear a helmet."),
    CHARGING(Visit.FIRST, "Battery and charging", "Battery and charging", "Ask the dealer for a charging point before you go. Charge for several minutes, not only for a second."),
    PAPERS(Visit.FIRST, "Papers and money", "Papers and money", "Read every paper before you pay the rest. Take your time, and never sign a blank form."),
    REPAIRS(Visit.DELIVERY, "Promised repairs", "Promised repairs", "Everything you found on the first visit. Look at each point yourself: a promise is not a repair."),
    HANDOVER(Visit.DELIVERY, "Last walk-round", "Last walk-round", "Look at the whole vehicle again. Scratches can happen during washing, fitting and transport."),
    HANDOVER_PAPERS(Visit.DELIVERY, "Delivery papers", "Delivery papers", "Check these before you drive away. Sign the delivery note last.");

    fun label(kind: VehicleKind) = if (kind == VehicleKind.CAR) carLabel else bikeLabel
    fun hint(kind: VehicleKind) = if (kind == VehicleKind.CAR) carHint else bikeHint

    /** The four outside zones, in the order of the walk. */
    val outside: Boolean get() = this == FRONT || this == RIGHT || this == REAR || this == LEFT

    companion object {
        /** Every label and hint, so a test can prove they are translated. */
        val allTexts: List<String> get() = entries.flatMap { listOf(it.carLabel, it.bikeLabel, it.carHint, it.bikeHint) }.distinct()
    }
}

/** The words of one check. [watch] is null where there is nothing between good and bad. */
data class ItemText(val title: String, val how: String, val good: String, val watch: String?, val problem: String, val action: String)

data class NewItem(
    val id: String,
    val zone: Zone,
    val english: ItemText,
    /** A problem here alone means: do not accept this vehicle. */
    val stop: Boolean = false,
    /** Part of the 10-minute version. */
    val quick: Boolean = false,
    /** Useful but not needed for a finished check, such as one that needs a special tool. */
    val optional: Boolean = false,
    /** Some vehicles do not have it, so "Does not apply" is offered. Never for a [stop] check. */
    val mayNotApply: Boolean = false,
    /** Papers hold personal data, so they offer no photo. */
    val photo: Boolean = true,
    val kind: VehicleKind? = null,
    val fuels: Set<NewFuel>? = null,
    val feature: Feature? = null,
    /** The right and left side share their wording. */
    val textId: String = id,
    /** Fuels for which a measured test replaces it. Still shown where it was answered before, so nothing found is lost. */
    val measured: Set<NewFuel> = emptySet(),
) {
    val text: ItemText get() = if (Lang.isHindi) NewChecklistHindi.byId[textId] ?: english else english

    fun appliesTo(s: NewSetup): Boolean =
        (kind == null || kind == s.kind) && (fuels == null || s.fuel in fuels) && (feature == null || feature in s.features) && (!s.quick || quick)
}

/** What the buyer chose at the start. Decides which checks are shown. */
data class NewSetup(
    val kind: VehicleKind = VehicleKind.CAR,
    val fuel: NewFuel = NewFuel.PETROL,
    val features: Set<Feature> = emptySet(),
    val quick: Boolean = false,
) {
    val items: List<NewItem> get() = NewChecklist.items.filter { fuel !in it.measured && it.appliesTo(this) }

    /** Two-wheelers use other plugs. */
    val hasScan: Boolean get() = kind == VehicleKind.CAR
}

val NewVehicleEntity.setup: NewSetup
    get() = NewSetup(
        kind = VehicleKind.entries.firstOrNull { it.name == kind } ?: VehicleKind.CAR,
        fuel = NewFuel.entries.firstOrNull { it.name == fuel } ?: NewFuel.PETROL,
        features = features.split(',').mapNotNull { f -> Feature.entries.firstOrNull { it.name == f } }.toSet(),
        quick = quick,
    )

/** The checks of this vehicle, with those that a test has replaced since they were answered. */
fun NewVehicleEntity.shownItems(answers: Map<String, Answer>): List<NewItem> =
    setup.items + NewChecklist.items.filter { setup.fuel in it.measured && it.appliesTo(setup) && answers[it.id]?.status?.judged == true }

val NewVehicleEntity.currentVisit: Visit get() = Visit.entries.firstOrNull { it.name == visit } ?: Visit.FIRST

fun NewVehicleEntity.with(s: NewSetup) =
    copy(kind = s.kind.name, fuel = s.fuel.name, features = s.features.filter { it in Feature.forKind(s.kind) }.joinToString(",") { it.name }, quick = s.quick)
