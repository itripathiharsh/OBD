package com.autopilot.obd.inspection

/**
 * One thing a person checks, with the three possible answers in plain words.
 * [action] is what to do when it is not good. [critical] marks faults that alone should stop a purchase.
 */
data class ChecklistItem(
    val id: String,
    val section: Section,
    val step: InspectionStep,
    val title: String,
    val how: String,
    val good: String,
    val watch: String?,
    val problem: String,
    val action: String,
    val weight: Int = 1,
    val critical: Boolean = false,
    /** Papers hold personal data, so they offer no photo. */
    val photo: Boolean = true,
)

/** What the adapter cannot see. Wording is generic; local rules and the maker's manual come first. */
object Checklist {
    val items: List<ChecklistItem> = buildList {
        fun paper(id: String, title: String, how: String, good: String, watch: String?, problem: String, action: String, weight: Int = 1, critical: Boolean = false) =
            add(ChecklistItem(id, Section.PAPERS, InspectionStep.PAPERS, title, how, good, watch, problem, action, weight, critical, photo = false))

        paper("chassis", "Chassis and engine numbers", "Compare the number stamped on the car with the registration certificate (RC). Look for grinding or re-stamping.",
            "Both match", "Hard to read", "Different or altered", "Do not buy. A wrong or altered number can mean a stolen or rebuilt car.", 3, true)
        paper("owner", "Seller is the owner", "Compare the name on the RC with the seller's ID.",
            "Same person", "Dealer or family member with proof", "Cannot prove it", "Ask for written authority from the registered owner before paying.", 2, true)
        paper("loan", "Loan cleared", "See whether the RC shows a bank (hypothecation). If it does, ask for the bank's NOC and closure letter.",
            "No loan, or NOC shown", "Loan being closed", "Loan open, no NOC", "The bank can claim the car. Pay only when the loan is closed and removed from the RC.", 2, true)
        paper("status", "RC status online", "Look the number up on the official Parivahan or mParivahan service. Check that it is active, not blacklisted, and valid for years to come.",
            "Active and valid", "Expires within 2 years", "Expired or blacklisted", "Do not buy until the RTO has cleared it. Check whether old cars are restricted in your city.", 2, true)
        paper("challan", "Unpaid challans", "Search the number on the official e-challan site.",
            "None", "A few unpaid", "Many or court cases", "Ask the seller to pay them before the transfer.")
        paper("insurance", "Insurance and claims", "Check that the policy is valid. Ask the insurer or seller about past claims: a large one points to an accident.",
            "Valid, no big claim", "Expired or small claims", "Large accident claim", "Ask for repair bills, then check the body and frame with extra care.")
        paper("service", "Service history", "Look for stamped records or bills. The kilometres must rise from one visit to the next.",
            "Complete, km rises", "Gaps in the history", "None, or km goes down", "Ask the service centre for its records. A falling figure means the odometer was changed.", 2)
        paper("keys", "Two keys and recalls", "Ask for both keys. Check with the maker whether a recall is still open on this car.",
            "Both keys, no recall", "One key or open recall", "Key does not work properly", "A coded key is expensive. Recall repairs are normally free at a dealer.")
        paper("puc", "Emission certificate", "Ask for the valid pollution (PUC) or emission certificate of your country.",
            "Valid", "Expired", "Failed the test", "A car that fails the emission test needs a repair first. Ask the seller to renew the certificate before the sale.")
        paper("gaskit", "CNG or LPG kit", "If the car runs on gas, check that the kit is entered on the registration and that the cylinder's pressure test is still valid.",
            "No kit, or registered and tested", "Cylinder test due soon", "Not registered, or test expired", "An unregistered kit can void the insurance. Have it entered and the cylinder tested before paying.", 2)
        paper("repairs", "Past breakdowns", "Ask directly: has it ever overheated, and was the engine, clutch or gearbox repaired? Ask for the bills.",
            "None, or repaired with bills", "Repaired without bills", "Overheated, or answers keep changing", "Overheating can warp the cylinder head. Have the cooling system and compression tested.", 2)
        paper("reason", "Reason for selling and use", "Ask why it is being sold, how often it is driven and whether it has stood unused.",
            "Clear reason, driven regularly", "Stood unused for months", "Keeps avoiding the question", "After a long rest check the battery, tyres, brakes and fuel. If the story does not fit, be careful.")
        paper("workshop", "Workshop check allowed", "Ask whether your own mechanic may look at the car before you pay.",
            "Yes, any workshop", "Only the seller's workshop", "Refused", "A seller with nothing to hide rarely refuses. Walk away, or lower your price for the risk.", 2)

        fun body(id: String, title: String, how: String, good: String, watch: String?, problem: String, action: String, weight: Int = 1, critical: Boolean = false) =
            add(ChecklistItem(id, Section.BODY, InspectionStep.BODY, title, how, good, watch, problem, action, weight, critical))

        body("frame", "Frame, pillars and floor", "With the doors, bonnet and boot open, look at the door pillars, the rails beside the engine and the boot floor under the spare wheel.",
            "Straight, factory welds", "Small repair", "Bent, cut or re-welded", "Structural damage. Do not buy without a body-shop inspection on a lift.", 3, true)
        body("flood", "Flood signs", "Lift the carpets and look under the seats and in the spare-wheel well. Look for silt, rust on seat rails, a water line, damp or a musty smell.",
            "Dry and clean", "Slight damp", "Silt, water line or rust", "Flood damage harms wiring for years. Walk away.", 3, true)
        body("gaps", "Panel gaps", "Compare the gaps around the bonnet, doors and boot on the left and right.",
            "Even on both sides", "Slightly uneven", "Clearly uneven", "Usually an accident repair. Ask which parts were replaced and why.", 2)
        body("paint", "Paint match", "Look along each panel in daylight for a different shade, rough surface or paint on rubber seals.",
            "Same everywhere", "One or two panels repainted", "Many panels repainted", "Ask what was repaired. Many repainted panels suggest a larger accident.", 2)
        body("bolts", "Bonnet, wing and door bolts", "See whether the paint on the bolt heads is untouched.",
            "Untouched", "A few marked", "Many marked or replaced", "The panels have been off. Ask for the repair bill.")
        body("rust", "Rust", "Check the wheel arches, door bottoms, sills and underside edges.",
            "None", "Surface rust", "Holes or bubbling", "Rust holes cost a lot to repair and come back.", 2)
        body("glass", "Glass and lamps", "Check for chips and cracks. See whether the date marks on the glass fit the age of the car.",
            "Good, dates fit", "Chip or one replaced", "Crack or several replaced", "A newer windscreen or lamps can point to a front accident.")

        fun tyres(id: String, title: String, how: String, good: String, watch: String?, problem: String, action: String, weight: Int = 1, critical: Boolean = false) =
            add(ChecklistItem(id, Section.TYRES, InspectionStep.TYRES, title, how, good, watch, problem, action, weight, critical))

        tyres("tread", "Tyre tread", "Measure the main grooves on all four tyres. They must be deeper than the built-in wear bars (1.6 mm).",
            "More than 3 mm", "1.6 to 3 mm", "At or below the bars", "Budget for new tyres before driving it regularly.", 2)
        tyres("tyreage", "Tyre age and damage", "Read the last four digits after DOT: 2321 means week 23 of 2021. Look for cracks and bulges. Check the spare too.",
            "Under 5 years, no damage", "5 years or more", "Cracked or bulging", "Replace damaged tyres before the test drive.", 2)
        tyres("wear", "Even wear", "Feel across each tyre from the inner to the outer edge.",
            "Even", "Slightly uneven", "One edge worn away", "Points to alignment, suspension or accident damage. Have it measured.", 2)
        tyres("discs", "Brake discs and pads", "Look through the wheels with a torch. Check disc edges, pad thickness and any wet marks.",
            "Good", "Will need pads soon", "Deep grooves or leaking", "Have the brakes repaired before driving.", 3)
        tyres("shocks", "Shock absorbers", "Push each corner down hard and let go. Look for oil on the dampers.",
            "Settles at once", "Bounces once or twice", "Keeps bouncing or leaks oil", "Get a quote for dampers, normally replaced in pairs.", 2)
        tyres("parking", "Handbrake", "Check that it holds the car on a slope, or that the car does not pull away easily against it.",
            "Holds firmly", "Needs a high pull", "Does not hold", "Needs adjustment or new linings or pads.")

        fun bay(id: String, title: String, how: String, good: String, watch: String?, problem: String, action: String, weight: Int = 1, critical: Boolean = false) =
            add(ChecklistItem(id, Section.ENGINE, InspectionStep.ENGINE_BAY, title, how, good, watch, problem, action, weight, critical))

        bay("cold", "Engine was cold", "Hold your hand near the engine before it is started.",
            "Cold", "Slightly warm", "Hot: warmed up before you came", "Come back for a cold start. A warm engine can hide starting trouble.", 1)
        bay("oil", "Engine oil", "Pull the dipstick and look inside the filler cap.",
            "Right level, looks normal", "Low or very dark", "Milky, or metal bits", "Milky oil can mean coolant is getting in. Get a mechanic before starting the engine again.", 3, true)
        bay("coolant", "Coolant", "Only when cold, look in the expansion tank. Never open a hot cooling system.",
            "Right level, clean", "Low or rusty", "Oily film, or empty", "Can mean a head-gasket fault. Ask for a pressure test.", 3, true)
        bay("leaks", "Leaks", "Look under the car, around the engine and at the gearbox for fresh wet spots.",
            "Dry", "Light sweating", "Dripping", "Find out which fluid it is and get a quote.", 2)
        bay("belts", "Belts and hoses", "Look for cracks and soft or swollen hoses. Ask when a timing belt, if fitted, was last changed.",
            "Good, change date known", "Worn or date unknown", "Cracked or damaged", "A broken timing belt can ruin an engine. Budget for a change if the date is unknown.")

        fun run(id: String, title: String, how: String, good: String, watch: String?, problem: String, action: String, weight: Int = 1, critical: Boolean = false) =
            add(ChecklistItem(id, Section.ENGINE, InspectionStep.IDLE, title, how, good, watch, problem, action, weight, critical))

        run("smoke", "Exhaust smoke", "Watch the exhaust at start and again when warm, with one short rev. A little white vapour when cold is normal.",
            "None once warm", "Light puff", "Steady blue, white or black", "Blue means burning oil, white can mean coolant, black means too much fuel. Get a mechanic's check.", 3)
        run("noise", "Engine noise", "Listen with the bonnet open, cold and warm.",
            "Smooth", "Ticking", "Knocking or grinding", "A deep knock can mean worn bearings, one of the most expensive repairs.", 3, true)

        fun cabin(id: String, title: String, how: String, good: String, watch: String?, problem: String, action: String, weight: Int = 1, critical: Boolean = false) =
            add(ChecklistItem(id, Section.CABIN, InspectionStep.CABIN, title, how, good, watch, problem, action, weight, critical))

        cabin("airbag", "Airbag and ABS lights", "Turn the ignition off and on. Both lights should come on for a few seconds, then go out. The adapter cannot read these systems.",
            "On, then off", "No such light on this car", "Stays on, or never comes on", "A light that never comes on may have been disabled after an accident. Have a maker-level scan done.", 3, true)
        cabin("bulb", "Check-engine light works", "With the ignition on and the engine off, the check-engine light should be on. Start the engine and it should go out.",
            "On, then off", null, "Never comes on, or stays on", "A light that never comes on may have been removed to hide a fault.", 2)
        cabin("belts_seat", "Seat belts", "Pull each belt out fully, let it return and tug it sharply.",
            "All lock and return", "Slow to return", "Frayed, cut or not locking", "Replace before carrying anyone in that seat.", 2)
        cabin("ac", "Air conditioning", "Run it at the coldest setting for five minutes.",
            "Cold", "Only cool", "Not cold, or noisy", "Ask for a leak test. A compressor is expensive.", 2)
        cabin("electrics", "Windows, locks, lights, wipers, horn", "Try every switch once, including the reverse camera and sensors.",
            "All work", "One or two do not", "Many do not", "Many faults together can be a sign of water damage.")
        cabin("wear_match", "Wear matches the kilometres", "Look at the pedals, steering wheel, gear knob and driver's seat.",
            "Fits the figure", "A little too worn", "Far too worn", "The car may have done more than the dashboard shows. Check the service records.", 2)

        fun drive(id: String, title: String, how: String, good: String, watch: String?, problem: String, action: String, weight: Int = 1, critical: Boolean = false) =
            add(ChecklistItem(id, Section.DRIVE, InspectionStep.DRIVE, title, how, good, watch, problem, action, weight, critical, photo = false))

        drive("brakes", "Braking", "On an empty road, brake normally and then firmly.",
            "Straight and firm", "Slight vibration", "Pulls aside or soft pedal", "Stop driving it. Have the brakes checked.", 3, true)
        drive("steering", "Steering", "On a flat, straight road, hold the wheel lightly.",
            "Runs straight", "Drifts slowly or vibrates", "Pulls strongly or feels loose", "May be alignment, tyres or bent suspension. Have it measured.", 2)
        drive("gearbox", "Gearbox and clutch", "Go through every gear, including reverse.",
            "Smooth", "A little jerky or stiff", "Grinds, slips or jumps out", "Gearbox work is expensive. Get a specialist's opinion.", 3)
        drive("ride", "Suspension noise", "Drive slowly over a rough patch, then turn fully both ways.",
            "Quiet", "Light rattle", "Knocks or clicks", "Worn joints, bushes or drive shafts. Get a quote.", 2)
        drive("pull", "Pulls well", "Accelerate steadily from low speed and climb a slope if there is one.",
            "Smooth and strong", "A little weak", "Hesitates or jerks", "Can be fuel, ignition, turbo or a blocked filter. Scan again after the drive.", 2)
        drive("restart", "Restarts when hot", "Switch off for two minutes after the drive, then start again.",
            "Starts at once", "Takes longer", "Hard to start", "Can be a weak battery, fuel pressure or a sensor fault.")
    }

    val byId: Map<String, ChecklistItem> = items.associateBy { it.id }

    fun check(item: ChecklistItem, answer: Answer?): Check {
        val a = answer ?: Answer()
        return Check(
            id = item.id, section = item.section, step = item.step, title = item.title, status = a.status,
            detail = when (a.status) {
                CheckStatus.GOOD -> item.good
                CheckStatus.WATCH -> item.watch ?: ""
                CheckStatus.PROBLEM -> item.problem
                else -> ""
            },
            source = CheckSource.YOU, critical = item.critical, weight = item.weight,
            action = if (a.status == CheckStatus.WATCH || a.status == CheckStatus.PROBLEM) item.action else "",
            note = a.note, photos = a.photos,
        )
    }

    /** Things no check in this app covers. Printed in every report. */
    val neverCovered = listOf(
        "Airbag, ABS and most gearbox fault memories. They need a maker-specific scanner.",
        "Hidden accident repairs. This inspection can only show signs.",
        "Proof that the odometer is genuine, even when every check agrees.",
        "Engine compression, gearbox internals and anything only visible on a lift.",
    )
}
