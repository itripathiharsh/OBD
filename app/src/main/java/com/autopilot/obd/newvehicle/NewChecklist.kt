package com.autopilot.obd.newvehicle

import com.autopilot.obd.newvehicle.NewFuel.CNG
import com.autopilot.obd.newvehicle.NewFuel.DIESEL
import com.autopilot.obd.newvehicle.NewFuel.ELECTRIC
import com.autopilot.obd.newvehicle.NewFuel.HYBRID
import com.autopilot.obd.newvehicle.NewFuel.PETROL
import com.autopilot.obd.newvehicle.VehicleKind.BIKE
import com.autopilot.obd.newvehicle.VehicleKind.CAR

/**
 * Every check for a new vehicle, in the order a person walks around it.
 *
 * Content and sources: docs/NEW_VEHICLE_PDI_GUIDE.md. Hindi wording: [NewChecklistHindi], by the same ids.
 * Ids are stored with the answers, so an id must never be reused for something else.
 */
object NewChecklist {
    private val ENGINE = setOf(PETROL, DIESEL, CNG, HYBRID)

    val items: List<NewItem> = buildList {
        fun add(
            zone: Zone, id: String, title: String, how: String, good: String, watch: String?, problem: String, action: String,
            stop: Boolean = false, quick: Boolean = false, optional: Boolean = false, mayNotApply: Boolean = false, photo: Boolean = true,
            kind: VehicleKind? = null, fuels: Set<NewFuel>? = null, feature: Feature? = null, textId: String = id, measured: Set<NewFuel> = emptySet(),
        ) = add(NewItem(id, zone, ItemText(title, how, good, watch, problem, action), stop, quick, optional, mayNotApply, photo, kind, fuels, feature, textId, measured))

        // -------------------------------------------------------------- before you go

        Zone.BEFORE.let { z ->
            add(z, "allowed", "Inspection agreed", "Ask in writing to see the vehicle at the stockyard before it is registered. A message is enough.",
                "Agreed, with a time", "Only at the showroom", "Refused", "Ask the manager, then the maker's customer care. Hold the final payment.", photo = false)
            add(z, "vinearly", "VIN given in advance", "Ask for the VIN (chassis number) of the vehicle kept for you.",
                "You have it", "Promised for later", "Refused", "Without it you cannot tell whether the vehicle was swapped.", photo = false)
            add(z, "booking", "Booking in writing", "Read the booking form: model, variant, colour, fuel, gearbox, accessories, discounts and delivery date.",
                "All in writing", "Something is missing", "Differs from what was agreed", "Have it corrected before you go.", photo = false)
            add(z, "featurelist", "Feature list saved", "Save the maker's official feature list for your exact variant on your phone.",
                "Saved", null, "Not found", "Ask the dealer for the brochure. Without it a missing feature is easy to overlook.", photo = false)
            add(z, "untouched", "Nothing fitted yet", "Tell the dealer not to fit any accessories before your inspection.",
                "Agreed", null, "Already fitted", "Fitting can hide or cause damage. Look closely around every accessory.", photo = false)
            add(z, "tools", "Things to take", "Phone with free storage, torch, tyre pressure gauge, soft cloth, small towel, USB cable, booking form, a second person, and an OBD adapter if you have one.",
                "Ready", "Some missing", "Nothing ready", "At least take a torch and a second person.", photo = false)
            add(z, "earthing", "Home wiring and earthing", "Have an electrician check the earthing, the cable and the load of your home connection before the charger team visits.",
                "Checked and suitable", "Not checked yet", "Needs work", "Weak earthing is a common reason for a delayed installation. Have it repaired first, by a licensed electrician.", photo = false, fuels = setOf(ELECTRIC))
        }

        // -------------------------------------------------------------- numbers and age

        Zone.IDENTITY.let { z ->
            add(z, "vin", "VIN (chassis number)", "Compare every character on the vehicle with the invoice and the insurance proposal.",
                "Same everywhere", "Hard to read", "Different", "Do not accept it. The papers or the vehicle are wrong.", stop = true, quick = true)
            add(z, "engineno", "Engine or motor number", "Compare the number on the engine or motor with the invoice. Ask the dealer to show you where it is.",
                "Same", "Could not be seen", "Different", "Do not accept it until the papers and the vehicle agree.", stop = true, quick = true)
            add(z, "made", "Month and year made", "Read the maker's plate. If it shows no month, ask the dealer to decode the VIN and write the date down.",
                "Within the last 3 months", "Older, with a reason", "Last year's stock, not told", "Three months is a rule of thumb. Older stock needs a closer look at battery and tyres, and last year's stock deserves a discount.", quick = true)
            add(z, "variant", "Model, variant and colour", "Compare model, variant, colour, fuel and gearbox with your booking form.",
                "All match", null, "Something differs", "Do not accept a different variant or colour.", stop = true)
            add(z, "odometer", "Odometer", "Switch the ignition on and photograph the reading.",
                "Under 100 km", "100 km or more, explained in writing", "100 km or more, not explained", "It may have been a demo vehicle or driven between cities. Ask for a written explanation or another vehicle.", stop = true, quick = true)
            add(z, "used", "Signs of earlier use", "Look for worn pedals or grips, dirty mats, a used seat, scratches at the key, and paired phones or saved trips in the screen.",
                "None", "Light marks", "Clearly used", "Ask in writing whether it was a test or display vehicle.")
        }

        // -------------------------------------------------------------- shared by the four sides of a car

        fun paint(z: Zone, p: String) = add(z, "$p.paint", "Paint", "Look along each panel at a low angle with a torch. Look for another shade, a rough surface, or paint on rubber seals.",
            "Same shade and shine", "Not sure", "Looks repainted", "It can mean repaired damage. Ask for another vehicle.", stop = true, quick = true, kind = CAR, textId = "side.paint")
        fun marks(z: Zone, p: String) = add(z, "$p.marks", "Scratches and dents", "Check every panel, edge, bumper corner and plastic part.",
            "None", "Tiny mark", "Scratch, dent or chip", "Photograph it and have the repair written down. Ask how it will be repaired.", kind = CAR, textId = "side.marks")
        fun gaps(z: Zone, p: String) = add(z, "$p.gaps", "Panel gaps", "Compare the gaps with the same place on the other side of the car.",
            "Even", "Slightly uneven", "Clearly uneven", "Ask for an adjustment. A clearly uneven gap can also mean damage.", kind = CAR, textId = "side.gaps")

        // -------------------------------------------------------------- front

        Zone.FRONT.let { z ->
            paint(z, "f"); marks(z, "f"); gaps(z, "f")
            add(z, "f.bolts", "Accident signs at the front", "Open the bonnet. Look at the bolts of the bonnet and front wings, and at the weld lines beside the engine.",
                "Bolts and paint untouched", "One bolt marked", "Turned bolts, new welds or bent metal", "Refuse it. Repaired cars have been sold as new.", stop = true, kind = CAR)
            add(z, "f.glass", "Windscreen", "Look for chips, cracks and scratches. Compare the maker and date marks with the other panes.",
                "Clear, marks agree", "Marks differ", "Chip, crack or scratch", "Ask why it was replaced, or have it replaced.", kind = CAR)
            add(z, "f.lamps", "Front lamps", "Look for cracks, moisture inside and a loose fit.",
                "Dry and firm", "Light mist", "Cracked, wet or loose", "Ask for a replacement.", kind = CAR)
            add(z, "f.radar", "Camera and radar areas", "Look at the top of the windscreen and the front badge or grille. No sticker, scratch or bent cover may be there.",
                "Clean and undamaged", "Dirty", "Scratched or bent", "Have it repaired and calibrated, with written proof.", kind = CAR, feature = Feature.ADAS)

            add(z, "b.lamp", "Headlamp and indicators", "Look for cracks, moisture and a loose fit.",
                "Dry and firm", "Light mist", "Cracked, wet or loose", "Ask for a replacement.", kind = BIKE)
            add(z, "b.fronttyre", "Front tyre and wheel", "Read the last four digits after DOT: 3526 means week 35 of 2026. Look for cuts, dents and wrong pressure.",
                "Recent and undamaged", "Over 6 months older than the vehicle", "Cut, bulge or bent wheel", "Six months is a rule of thumb. Ask for a replacement.", quick = true, kind = BIKE)
            add(z, "b.fork", "Front suspension", "Hold the front brake and press down. Look for oil on the fork tubes.",
                "Smooth and dry", "Stiff", "Oil or knocking", "Have it repaired before delivery.", kind = BIKE)
            add(z, "b.steer", "Steering", "Turn fully both ways. Cables must not pull, and nothing may stick.",
                "Moves freely", "Cable is tight", "Sticks or knocks", "Have it adjusted before you ride.", kind = BIKE)
            add(z, "b.brakedisc", "Front brake", "Look at the disc or drum. With the wheel off the ground on the main stand, it should turn freely.",
                "Clean, turns freely", "Light rubbing", "Damaged or drags", "Have it repaired before you ride.", kind = BIKE)
        }

        // -------------------------------------------------------------- right and left side

        fun side(z: Zone, p: String) {
            paint(z, p); marks(z, p); gaps(z, p)
            fun s(id: String, title: String, how: String, good: String, watch: String?, problem: String, action: String, stop: Boolean = false, quick: Boolean = false) =
                add(z, "$p.$id", title, how, good, watch, problem, action, stop, quick, kind = CAR, textId = "side.$id")
            s("doors", "Doors", "Open and close both doors. Try the child lock on the rear door.",
                "Close easily and line up", "Need a push", "Rub, sag or do not lock", "Ask for an adjustment.")
            s("seals", "Rubber seals", "Follow the rubber of every door and window with a finger.",
                "No tears or gaps", "Loose in one place", "Torn or missing", "It will leak in the rain. Have it replaced.")
            s("glass", "Side glass and mirror", "Look for chips and scratches. The maker and date marks should agree on all panes.",
                "Clear, marks agree", "Marks differ", "Chip, crack or scratch", "Ask why one was replaced, or have it replaced.")
            s("tyres", "Both tyres", "Read the last four digits after DOT: 3526 means week 35 of 2026. It may be only on the inner side. Compare the size with the door-frame label. Look for cuts and bulges.",
                "Recent, right size, undamaged", "Over 6 months older than the car", "Cut, bulge or wrong size", "Six months is a rule of thumb. Ask for new tyres before delivery.", quick = true)
            s("wheels", "Wheels and brake discs", "Count the nuts. Look for scratches, dents and missing caps, and at the disc behind the wheel. A light film of rust on the disc is normal.",
                "Complete, disc smooth", "Scratched wheel", "Nut missing, deep rust or grooves", "Deep rust on the disc means long storage. Have it repaired or replaced.")
            s("rust", "Rust", "Look at the door bottoms, hinges and lower edges with a torch.",
                "None", null, "Rust on the body", "Refuse body rust on a new car.", stop = true)
        }

        side(Zone.RIGHT, "r")
        Zone.RIGHT.let { z ->
            add(z, "pressure", "Tyre pressure", "Measure all four tyres cold and compare with the door-frame label.",
                "As on the label", "Too high from storage", "Very low in one tyre", "Have it corrected. One low tyre may have a leak.", kind = CAR)
            add(z, "b.tank", "Tank and right panels", "Look for scratches, dents, another shade and uneven gaps.",
                "Perfect", "Tiny mark", "Scratch, dent or repaint", "Photograph it. A repaint can mean a fall: ask for another vehicle.", quick = true, kind = BIKE)
            add(z, "b.exhaust", "Exhaust and engine covers", "Look for scrapes, dents and rust, also underneath.",
                "Clean", "Light mark", "Scraped, dented or rusty", "Scrapes can mean a fall. Ask for a replacement.", kind = BIKE, fuels = ENGINE)
            add(z, "b.rightfit", "Footrests, lever and pedal", "Look for scraped ends. Fold and press each one.",
                "Straight and firm", "Loose", "Scraped or bent", "Scraped ends can mean a fall. Ask in writing what happened.", kind = BIKE)
        }

        // -------------------------------------------------------------- rear

        Zone.REAR.let { z ->
            paint(z, "b"); marks(z, "b"); gaps(z, "b")
            add(z, "b.glass", "Rear glass and heating lines", "Look for chips. Follow each thin heating line across the glass: peeling off storage stickers can break one.",
                "Clear, every line whole", "Not sure", "Broken line, chip or crack", "A broken line stays misted. Have the glass repaired or replaced.", mayNotApply = true, kind = CAR)
            add(z, "b.lamps", "Rear lamps", "Look for cracks, moisture inside and a loose fit.",
                "Dry and firm", "Light mist", "Cracked, wet or loose", "Ask for a replacement.", kind = CAR)
            add(z, "b.floor", "Under the boot floor", "Lift the floor and the spare wheel. Look at the welds and paint, and feel for water.",
                "Factory welds, dry", "Dusty", "New welds, bent metal, water or silt", "It can mean an accident or a flood. Refuse it.", stop = true, kind = CAR)
            add(z, "b.spare", "Spare wheel or repair kit", "Check date, size, condition and pressure. Some cars have a repair kit instead.",
                "Good", "Low pressure", "Damaged, old or missing", "Have it replaced or supplied.", kind = CAR)
            add(z, "b.tools", "Tools", "Jack, handle, wheel spanner, towing hook, warning triangle, and the key for wheel locks.",
                "All there", "One missing", "Several missing", "Have the missing tools written down and supplied.", kind = CAR)
            add(z, "b.boot", "Boot lid and fuel flap", "Open and close the boot from the key, the inside and by hand. Open the fuel or charging flap.",
                "All work", "Stiff", "Does not open or close", "Have it adjusted.", kind = CAR)
            add(z, "b.badges", "Badges and trims", "Compare badges, rails, mud flaps, wiper and aerial with your feature list.",
                "All present and firm", "One loose", "Missing or wrong", "Write down what is missing.", kind = CAR)
            add(z, "underbody", "Underbody", "Crouch at the front, sides and rear with a torch. Never go under a car held only by a jack.",
                "No scrapes, dents or drips", "Light scrape", "Dent, deep scrape or drip", "It can be transport damage. Ask for an inspection on a lift.", kind = CAR)

            add(z, "b.tail", "Tail lamp and plate holder", "Look for cracks, moisture and a loose fit.",
                "Dry and firm", "Slightly loose", "Cracked, wet or broken", "Ask for a replacement.", kind = BIKE)
            add(z, "b.reartyre", "Rear tyre and wheel", "Read the last four digits after DOT, and look for cuts, dents and wrong pressure.",
                "Recent and undamaged", "Over 6 months older than the vehicle", "Cut, bulge or bent wheel", "Six months is a rule of thumb. Ask for a replacement.", quick = true, kind = BIKE)
            add(z, "b.rearshock", "Rear suspension", "Press the seat down and let go. Look for oil.",
                "Smooth and dry", "Stiff", "Oil or knocking", "Have it repaired before delivery.", kind = BIKE)
            add(z, "b.guard", "Grab rail and saree guard", "Pull them gently and look for rust.",
                "Present and firm", "Slightly loose", "Missing or rusty", "Have it supplied or replaced.", mayNotApply = true, kind = BIKE)
        }

        // -------------------------------------------------------------- left side

        side(Zone.LEFT, "l")
        Zone.LEFT.let { z ->
            add(z, "gauge", "Paint depth gauge (pro)", "Only if you have one. Measure the roof first, then several points on every metal panel. Factory paint is usually similar all round.",
                "Similar on all panels", "One panel a little higher", "One panel much higher", "A big jump suggests a repaint or filler. Plastic bumpers cannot be measured, and film adds to the reading.", optional = true, kind = CAR)
            add(z, "b.leftpanel", "Left panels", "Look for scratches, dents, another shade and uneven gaps.",
                "Perfect", "Tiny mark", "Scratch, dent or repaint", "Photograph it. A repaint can mean a fall: ask for another vehicle.", quick = true, kind = BIKE)
            add(z, "b.chain", "Chain or belt", "Look at tension and lubrication. Scooters have a closed cover, so nothing can be seen.",
                "Right tension, clean", "Dry or slightly loose", "Very loose or rusty", "The dealer must adjust it before delivery.", mayNotApply = true, kind = BIKE)
            add(z, "b.stand", "Side stand and main stand", "Use both. With the side stand down, many vehicles must not start or move off.",
                "Firm, safety cut-off works", "Stiff", "Loose, or cut-off does not work", "Have it repaired before you ride.", kind = BIKE)
        }

        // -------------------------------------------------------------- cabin

        Zone.CABIN.let { z ->
            add(z, "water", "Signs of water", "Lift the mats, press the carpet, and look under the seats. Smell the closed cabin.",
                "Dry, no smell", "Slight smell", "Damp, silt or rust under the seats", "It can mean a flood or a leak. Refuse it.", stop = true, quick = true, kind = CAR)
            add(z, "trim", "Seats and trim", "Look for stains, tears, scratches and loose pieces, also on the roof lining.",
                "Clean and firm", "Small stain", "Torn, scratched or loose", "Have the repair written down.", kind = CAR)
            add(z, "seats", "Seat movement", "Slide, recline, height, headrests and folding. Also heating, cooling and memory if fitted.",
                "All work", "Stiff", "One does not work", "Have it repaired before delivery.", kind = CAR)
            add(z, "belts", "Seat belts", "On every seat: pull out, let it return, then pull sharply so it locks. Check the reminder.",
                "Lock and return", "Slow to return", "Does not lock or return", "Nobody may sit there until it is repaired.", kind = CAR)
            add(z, "isofix", "Child-seat points", "Find the ISOFIX and top-tether points if your variant lists them.",
                "Present", "Hard to reach", "Missing", "Compare with the feature list and ask in writing.", mayNotApply = true, kind = CAR)
            add(z, "windows", "Windows and locks", "Each window from its own switch and from the driver's. Try central locking and the window lock.",
                "All work", "Slow or noisy", "One does not work", "Have it repaired before delivery.", quick = true, kind = CAR)
            add(z, "pinch", "Anti-pinch windows", "For one-touch windows: hold a rolled towel in the closing window. It must stop and go back. Never use a hand or finger.",
                "Stops and goes back", null, "Keeps pushing", "Dangerous for children. Have it repaired before delivery.", mayNotApply = true, kind = CAR)
            add(z, "sunroof", "Sunroof", "Open, tilt, close and use the shade. Test its anti-pinch with a rolled towel, never a hand.",
                "Smooth, stops for the towel", "Noisy", "Sticks, or keeps pushing", "Have it repaired. Ask for the drains and seal to be checked too.", kind = CAR, feature = Feature.SUNROOF)
            add(z, "keys", "Both keys", "With each key: lock, unlock, boot and start. Take out the hidden metal key and try it in the door.",
                "Both fully work", "Weak battery", "One missing or not working", "Do not take the vehicle with one key.", quick = true, kind = CAR)
            add(z, "keyless", "Keyless entry", "With the key in your pocket, touch every door handle that has a sensor. Then walk away with the key and try again: it must stay locked.",
                "Opens with the key, not without", "One handle does not react", "Opens without the key", "Have it repaired before delivery.", mayNotApply = true, kind = CAR)
            add(z, "immobiliser", "Steering lock and immobiliser", "Ignition off, key out: turn the wheel until it locks. Some new cars have no such lock. The key symbol must go out when you start.",
                "Locks, key symbol goes out", "No lock on this model", "Does not lock, or symbol stays on", "Have it diagnosed before delivery.", kind = CAR)
            add(z, "mirrors", "Mirrors", "Adjust, fold and heat the outer mirrors. Try day and night on the inner one.",
                "All work", "Noisy", "One does not work", "Have it repaired.", kind = CAR)
            add(z, "wheel", "Steering wheel", "Move it up, down, in and out. Press the horn and every button.",
                "All work", "Stiff", "One does not work", "Have it repaired.", kind = CAR)
            add(z, "lights", "All lamps", "One person outside: low, high, fog, day lamps, indicators, hazard, brake, reverse, number plate. Then the cabin and boot lamps.",
                "All work", "Badly aimed", "One does not work", "Have it repaired before you drive.", quick = true, kind = CAR)
            add(z, "wipers", "Wipers and washers", "All speeds, front and rear, with water. Try the rain sensor if fitted.",
                "Clean sweep", "Streaks", "Do not work", "Have the blades or the pump replaced.", kind = CAR)
            add(z, "screen", "Screen and sound", "Touch, radio, every speaker, a Bluetooth call, Android Auto or CarPlay, and navigation.",
                "All work", "Slow or needs an update", "Something does not work", "Ask for an update or a replacement.", quick = true, kind = CAR)
            add(z, "usb", "Charging sockets", "Try every USB and the 12 V socket with your own phone.",
                "All charge", "Slow", "One does not work", "Have it repaired.", kind = CAR)
            add(z, "wireless", "Wireless charger", "Lay your phone on it for two minutes, without a thick cover.",
                "Charges", "Stops or gets hot", "Does not charge", "Try another phone, then have it repaired.", kind = CAR, feature = Feature.WIRELESS)
            add(z, "camera", "Reverse camera and sensors", "Select reverse. Let a person stand well behind and to the side.",
                "Clear picture, correct beeps", "Dirty or late", "No picture, or false beeps", "Have it repaired.", mayNotApply = true, kind = CAR)
            add(z, "camera360", "360° camera", "Look at all four views. The joins between them should meet.",
                "All four clear and joined", "Joins do not meet", "One view missing", "Ask for a calibration or repair, with written proof.", kind = CAR, feature = Feature.CAMERA_360)
            add(z, "hud", "Head-up display", "Switch it on. Change its height and brightness, and compare its speed with the dashboard.",
                "Clear and correct", "Double image", "Does not work", "Have it adjusted or repaired.", kind = CAR, feature = Feature.HUD)
            add(z, "esim", "eSIM active", "Look in the car's connection menu for the network and the activation status.",
                "Active, with network", "Activation is pending", "No eSIM or no network", "Ask for a written date. Until it is active, app and emergency call may not work.", feature = Feature.CONNECTED)
            add(z, "account", "Connected app", "Pair the vehicle with your own account. Try lock and location.",
                "Works in your account", "Waiting for registration", "Another account is linked", "The dealer must remove every other account. Otherwise someone else may see where you drive.", feature = Feature.CONNECTED)
            add(z, "clock", "Trip meter and service reminder", "Look through the menus.",
                "Correct, nothing overdue", "Not reset", "Service overdue", "Ask why, and have it reset before delivery.", kind = CAR)

            add(z, "b.switches", "Switches, horn and lamps", "Low, high, pass light, indicators, brake lamp from both brakes, and horn.",
                "All work", "One is weak", "One does not work", "Have it repaired before you ride.", quick = true, kind = BIKE)
            add(z, "b.display", "Display", "All digits, buttons, clock and trip meter.",
                "Clear, all work", "Needs setting", "Dark spots or not working", "Ask for a replacement.", kind = BIKE)
            add(z, "b.keys", "Both keys and locks", "Try each key: start, steering lock, seat and fuel cap.",
                "Both fully work", "Stiff", "One missing or not working", "Do not take the vehicle with one key.", quick = true, kind = BIKE)
            add(z, "b.seat", "Seat and storage", "Open and close the seat. Look for tears, water and a loose fit.",
                "Clean and firm", "Stiff lock", "Torn or loose", "Have it repaired.", kind = BIKE)
            add(z, "b.usb", "USB socket", "Try it with your own phone.",
                "Charges", "Slow", "Does not charge", "Have it repaired.", mayNotApply = true, kind = BIKE)
            add(z, "b.bolts", "Bolts", "Look at the axles, handlebar, brakes, mirrors and stand. Nothing may move by hand.",
                "Tight", null, "Loose", "The dealer must tighten all of them to the maker's figure before you ride.", kind = BIKE)
        }

        // -------------------------------------------------------------- under the bonnet

        Zone.ENGINE.let { z ->
            add(z, "leaks", "Leaks", "Look at the ground and under the engine or motor with a torch.",
                "Dry", "One old mark", "Fresh drips or wet parts", "Refuse it until the cause is found and repaired in writing.", stop = true, quick = true)
            add(z, "oil", "Engine oil", "On level ground, check the dipstick or the window. Some cars show it only in the menu.",
                "Between MIN and MAX, clean", "Close to MIN", "Below MIN or very dark", "Ask why. Do not let them only top it up.", fuels = ENGINE)
            add(z, "coolant", "Coolant", "Read the tank from outside. Never open it hot.",
                "Between the marks", "At the lower mark", "Below the mark", "Have the system checked for a leak.", mayNotApply = true)
            add(z, "brakefluid", "Brake fluid", "Read the tank from outside.",
                "Between the marks", "At the lower mark", "Below the mark", "It can mean a leak. Do not drive it until the cause is found.", stop = true)
            add(z, "washer", "Washer fluid", "Look at the tank.",
                "Filled", "Low", "Empty or leaking", "Have it filled and checked.", kind = CAR)
            add(z, "battery", "12 V battery", "Look at the terminals and the date on the case. Electric vehicles have one too.",
                "Clean, tight, recent", "Older than the vehicle", "Loose, corroded or swollen", "Ask for a battery test or a new battery.")
            add(z, "voltage", "Battery voltage", "With a meter, after 30 minutes at rest. About 12.6 V is full. This is for normal lead batteries.",
                "About 12.6 V", "About 12.4 V", "Below 12.2 V", "Have it charged and tested again. Long storage weakens a battery.", optional = true)
            add(z, "wiring", "Wiring and hoses", "Look for loose plugs, rubbing cables, tape and chewed wires.",
                "Factory-neat", "One loose clip", "Cut, chewed or taped", "Rats can damage vehicles in storage. Ask for a written repair, not tape.")
            add(z, "dpf", "Particulate filter", "Ask how the filter cleans itself and whether your daily trips are long enough.",
                "Explained and suitable", "Mostly short trips", "Nobody could explain", "Many short trips can block it. Read the manual before you pay.", photo = false, fuels = setOf(DIESEL))
            add(z, "adblue", "AdBlue", "If the car uses it, check the level in the menu and find the filler.",
                "Filled, filler shown", "Low", "Warning shown", "Have it filled before delivery.", mayNotApply = true, fuels = setOf(DIESEL))
            add(z, "cngvalve", "CNG filling valve", "Look at the valve, its cap and the pipes near it.",
                "Clean, cap fitted", "Cap missing", "Damaged", "Do not fill gas until it is repaired.", fuels = setOf(CNG))
        }

        // -------------------------------------------------------------- start and drive

        Zone.DRIVE.let { z ->
            add(z, "warning", "Warning lights", "Ignition on: the warning lights come on. Start: they must all go out. On a two-wheeler the ABS light goes out after you move.",
                "On, then off", null, "One stays on, or never comes on", "Refuse it until it is diagnosed and repaired.", stop = true, quick = true)
            add(z, "coldstart", "Cold start", "Ask beforehand that nobody warms it up. Feel that the engine is cold.",
                "Starts at once", "It was already warm", "Slow or needs several tries", "Check the battery, then ask for a diagnosis.", fuels = ENGINE)
            add(z, "sound", "Engine sound", "Listen at idle, from outside and inside.",
                "Smooth", "Ticking that fades", "Knocking or grinding", "Refuse it.", stop = true, fuels = ENGINE)
            add(z, "smoke", "Exhaust smoke", "Watch at the start and again when warm.",
                "None, or white vapour when cold", "Vapour for long", "Blue or black smoke", "Refuse it until the cause is found.", fuels = ENGINE)
            add(z, "gassmell", "Smell of gas", "Smell near the cylinder, the pipes and inside.",
                "None", null, "Any smell of gas", "Switch off, open the doors, keep away from flames, and refuse it.", stop = true, quick = true, fuels = setOf(CNG))
            add(z, "changeover", "Petrol and gas change", "Change between both fuels while driving.",
                "Smooth", "Small jerk", "Stalls or does not change", "Have it diagnosed before delivery.", fuels = setOf(CNG))
            add(z, "ac", "Air conditioning", "Coldest setting, every fan speed and every vent, also in the rear.",
                "Cold within 3 minutes", "Weak at one vent", "Not cold, or smells", "Ask for a pressure and leak test.", quick = true, kind = CAR)
            add(z, "heater", "Heater and demister", "Warm air at the windscreen. Switch on the rear glass heating and feel it after a few minutes.",
                "Both work", "Slow", "One does not work", "Have it repaired.", kind = CAR)
            add(z, "gears", "Clutch and gears", "Every gear and reverse. Automatic: P, R, N, D and the paddles.",
                "Smooth", "A little stiff", "Jerks, grinds or slips", "Ask for a diagnosis.", mayNotApply = true, fuels = ENGINE)
            add(z, "selector", "Drive selector", "Try reverse, neutral, drive and every drive mode.",
                "Smooth", "Delay", "Jerks or does not engage", "Ask for a diagnosis.", fuels = setOf(ELECTRIC))
            add(z, "regen", "Regenerative braking", "Try every level at low speed.",
                "Smooth", "Uneven", "Jerks or shows a warning", "Ask for a diagnosis.", mayNotApply = true, fuels = setOf(ELECTRIC, HYBRID))
            add(z, "hybridswitch", "Engine and motor change", "Feel the change between motor and engine.",
                "Hardly felt", "Small jerk", "Hard jerk or warning", "Ask for a diagnosis.", fuels = setOf(HYBRID))
            add(z, "brakes", "Brakes", "Brake gently, then firmly, at low speed in a safe place.",
                "Straight and firm", "A little noise", "Pulls, soft or weak", "Refuse it until it is repaired.", stop = true)
            add(z, "steering", "Steering and direction", "Turn fully both ways. Then hold lightly on a straight, flat road.",
                "Quiet, runs straight", "Slightly off centre", "Pulls, knocks or grinds", "Ask for a wheel alignment and check.")
            add(z, "suspension", "Suspension", "Drive slowly over a rough patch.",
                "No knocks", "One soft noise", "Knocks", "Ask for a check on a lift.")
            add(z, "handbrake", "Handbrake", "Hold it on a slope. Try auto-hold if fitted.",
                "Holds", "Needs a strong pull", "Moves", "Have it adjusted before delivery.", kind = CAR)
            add(z, "adas", "Driver assistance ready", "Look in the menu. No message about camera, radar or calibration may be shown.",
                "Ready, no message", "Switched off", "Warning or not available", "Ask for a calibration and written proof.", kind = CAR, feature = Feature.ADAS)
            add(z, "rattles", "Noises", "Radio off, windows closed, on a rough road.",
                "Quiet", "One small rattle", "Several, or loud", "Write down where, and have it repaired.", kind = CAR)
            add(z, "afterdrive", "After the drive", "Look again for leaks, smells and warning lights. Clear water from the air conditioning is normal.",
                "None", null, "Leak, smell or warning light", "Do not accept it until the cause is found.", stop = true)
        }

        Zone.SCAN.let { z ->
            add(z, "warmup", "Temperature and idle", "Open the Live page and let the engine warm up. The temperature must rise and then stay steady, and the engine speed must be even.",
                "Rises, then steady", "Still cold", "Keeps rising, or engine speed swings", "Switch the engine off if it gets too hot. Ask for a diagnosis.", optional = true, photo = false, kind = CAR, fuels = ENGINE, measured = NewFuel.OWN_START)
        }

        // -------------------------------------------------------------- battery and charging

        Zone.CHARGING.let { z ->
            val ev = setOf(ELECTRIC)
            add(z, "soh", "Battery health", "Ask for the official battery health (SoH) report.",
                "Close to 100%", "No report given", "Clearly below 100%", "Ask for a written explanation.", quick = true, fuels = ev)
            add(z, "port", "Charging port and cable", "Look for damage and dirt. Lock and release the plug.",
                "Clean, locks and releases", "Stiff", "Damaged or does not lock", "Have it replaced.", fuels = ev)
            add(z, "release", "Manual charge-port release", "Ask where the emergency release is and have it shown. It frees the plug if the lock fails. Follow the manual.",
                "Shown, and it works", "Shown only", "Nobody knows where", "Ask for the page in the manual before delivery.", mayNotApply = true, kind = CAR, fuels = ev)
            add(z, "accharge", "Normal charging", "Plug in the supplied charger for several minutes.",
                "Starts and stays on", "Second try needed", "Stops or does not start", "Do not accept it until it charges.", stop = true, quick = true, fuels = ev)
            add(z, "dccharge", "Fast charging", "If a DC charger is nearby, try it for a few minutes.",
                "Starts and holds", "Slow", "Stops or does not start", "Ask for a written test result.", optional = true, mayNotApply = true, fuels = ev)
            add(z, "charger", "Charger supplied", "Compare type, power and serial number with the invoice.",
                "New, matches", "No serial on the invoice", "Different or used", "Have it corrected in writing.", fuels = ev)
            add(z, "homecharger", "Home charger", "Who installs it, by when, at what cost, and what earthing and load does your home need?",
                "All in writing", "Date still open", "Nothing agreed", "Settle it before delivery.", photo = false, mayNotApply = true, fuels = ev)
            add(z, "v2l", "V2L adapter", "If your variant can power other devices, find the adapter and try a small device.",
                "Supplied and works", "Not tried", "Missing or does not work", "Compare with the feature list. Have it supplied.", mayNotApply = true, fuels = ev)
            add(z, "range", "Range shown", "Compare the range on the display with the charge level. The claimed range is rarely reached on real roads.",
                "Reasonable", "A little low", "Far too low", "Ask for a battery check.", fuels = ev)
            add(z, "software", "Software", "Ask for the version and any updates that are waiting.",
                "Up to date", "Update waiting", "Nobody could tell", "Have it updated before delivery.", fuels = ev)
            add(z, "b.removable", "Removable battery", "Take it out, put it back and lock it. Look for dents.",
                "Fits and locks", "Stiff", "Dented or does not lock", "Do not use a dented battery. Ask for a new one.", mayNotApply = true, kind = BIKE, fuels = ev)
            add(z, "vent", "Hybrid battery vent", "Find the air vent, often near the rear seat. It must be free.",
                "Clear", "Dusty", "Blocked", "Have it cleaned. Never cover it with bags.", mayNotApply = true, fuels = setOf(HYBRID))
            add(z, "battwarranty", "Battery warranty", "Years, km, the health limit, and what cancels it.",
                "In writing", "Only told", "Nobody could tell", "Get it in writing before you pay.", photo = false, fuels = setOf(ELECTRIC, HYBRID))
            add(z, "emergency", "Towing and emergency", "Ask how it may be towed, and for the roadside number.",
                "Explained", "Only the number", "Nobody could tell", "Ask for the page in the manual.", photo = false, fuels = setOf(ELECTRIC, HYBRID))
        }

        // -------------------------------------------------------------- papers and money

        Zone.PAPERS.let { z ->
            add(z, "invoice", "Invoice", "Name, address, VIN, engine number, variant, colour, every charge and every discount.",
                "All correct", "Small spelling error", "Wrong number, price or name", "Have it corrected before registration.", quick = true, photo = false)
            add(z, "charges", "Every charge explained", "Ex-showroom, road tax, registration, insurance, accessories and extended warranty, each on its own line.",
                "All clear", "One is unclear", "Handling or logistics charge", "Ask for its legal basis in writing. You do not have to accept it unread.", photo = false)
            add(z, "receipts", "Receipts", "One for every payment, also for the booking amount. Pay the dealership's account, never a person's.",
                "One for each payment", "One is missing", "Asked to pay a person", "Do not pay without a receipt in the dealership's name.", photo = false)
            add(z, "insurance", "Insurance proposal", "Compare with other quotes. Check name, VIN, engine number, value (IDV), add-ons and nominee. You may choose the insurer.",
                "Correct, freely chosen", "Not compared", "Wrong, or forced on you", "Have it corrected, or bring your own policy.", quick = true, photo = false)
            add(z, "form20", "Registration application (Form 20)", "Read every field before you sign. Never sign it blank.",
                "Filled in correctly", "Not shown yet", "Blank or wrong", "Do not sign until it is complete.", photo = false)
            add(z, "form2122", "Sale and roadworthiness (Forms 21, 22)", "Ask for the dealer's sale certificate and the maker's roadworthiness certificate.",
                "Both seen", "Only one", "Refused", "They are needed for registration. Ask in writing.", photo = false)
            add(z, "loan", "Loan terms", "Amount, rate, months, fees and any insurance added to it.",
                "As agreed", "Unclear fee", "Differs from the offer", "Do not sign until it is corrected.", photo = false, mayNotApply = true)
            add(z, "lender", "Lender in the registration", "The bank must be entered correctly in the registration application. Form 34 is for adding a lender after registration: if you are given one, read it and never sign it blank.",
                "Bank named correctly", "Not shown yet", "Wrong, or left out", "Have it corrected before registration. A mistake is hard to change later.", photo = false, mayNotApply = true)
            add(z, "tcs", "Tax collected (TCS)", "For vehicles above ₹10 lakh, 1% is shown on the invoice. Check that your PAN is correct.",
                "Shown, PAN correct", "Not shown", "PAN wrong", "Have it corrected. You can claim it in your income tax return.", photo = false, mayNotApply = true)
            add(z, "cngpapers", "CNG papers", "The registration application must say CNG. The cylinder number must match its certificate, with a valid test date.",
                "All match", "Certificate comes later", "Different or missing", "Do not register it until this is right.", photo = false, fuels = setOf(CNG))
            add(z, "dealersheet", "Dealer's own inspection sheet", "Ask for the dealer's signed PDI sheet with your VIN.",
                "Signed, with your VIN", "Promised", "Refused", "Ask for a copy in writing.", photo = false)
        }

        // -------------------------------------------------------------- delivery day

        Zone.HANDOVER.let { z ->
            add(z, "h.vin", "Same vehicle", "Compare the VIN again. It must be the vehicle you inspected.",
                "Same VIN", null, "Another vehicle", "Do not accept it. Start a new check for the other vehicle.", stop = true, quick = true)
            add(z, "h.walk", "New damage", "Walk around once more, in daylight. Look at the wheels and bumpers too.",
                "None", "Tiny mark", "New scratch or dent", "Write it on the delivery note before you sign.", quick = true)
            add(z, "h.odometer", "Odometer again", "Compare with your first photo.",
                "Almost the same", "Up to 50 km more", "Far more", "Ask in writing who drove it and where.")
            add(z, "h.accessories", "Accessories", "Each one is the promised brand, firmly fitted, and works. No wires were cut.",
                "All as promised", "One missing", "Wrong, or wires cut", "Cut wires can affect the warranty. Have it written down.", mayNotApply = true)
            add(z, "h.count", "Count everything", "Two keys, tools, spare wheel or kit, mats, papers, and the charger or cables if electric.",
                "All there", "One missing", "Several missing", "Write each missing part on the delivery note.", quick = true)
            add(z, "h.photos", "Your own photos", "All sides, odometer, VIN plate and tyres.",
                "Taken", null, "Not taken", "Take them now. They are your proof of the condition at handover.")
            add(z, "h.demo", "Demonstration", "Lamps, screen, cruise control, driver assistance, spare wheel and emergency start.",
                "Shown", "Partly", "Not shown", "Ask for it before you leave.", photo = false)
            add(z, "h.plastic", "Protective plastic", "Remove it from the seats, above all where it covers a side airbag. Thick seat covers can block one too.",
                "Removed", null, "Still on", "Have it removed. A covered airbag may not open.", kind = CAR)
            add(z, "h.fuel", "Fuel or charge", "New vehicles are often handed over nearly empty.",
                "Enough to get home", "Low", "Empty", "Fill or charge first.", photo = false)
            add(z, "h.helmets", "Helmets", "Ask what is included, and look for the ISI mark. Reports differ on whether two helmets are compulsory.",
                "Given, ISI mark", "One only", "None, though promised", "Ask for what was promised in writing.", kind = BIKE)
        }
        Zone.HANDOVER_PAPERS.let { z ->
            add(z, "p.registration", "Registration", "The number is issued, or you hold a valid temporary registration.",
                "Issued", null, "Neither", "Do not drive it. A dealer may not hand it over without one.", stop = true, quick = true, photo = false)
            add(z, "p.insurance", "Insurance is active", "Read the start date and time, name, VIN and engine number.",
                "Active and correct", null, "Not active or wrong", "Do not drive it until it is active.", stop = true, quick = true, photo = false)
            add(z, "p.lender", "Lender in the record", "Compare the bank's name in the registration record with your loan.",
                "Correct", "Not visible yet", "Wrong or missing", "Ask the dealer and the bank to correct it. Adding a lender after registration needs Form 34.", photo = false, mayNotApply = true)
            add(z, "p.plate", "Number plate (HSRP)", "New vehicles come with it. Compare the number.",
                "Fitted and correct", "Comes later", "Wrong, or charged extra", "Ask for a written date, and question an extra charge.")
            add(z, "p.fastag", "FASTag", "Fitted, active, and in your name and number.",
                "Active, your name", "Not active yet", "Missing or another name", "Have it corrected before the first toll.", photo = false, kind = CAR)
            add(z, "p.warranty", "Warranty", "It starts on the delivery date and is stamped. An extended warranty comes from the maker.",
                "Stamped, right date", "Comes later", "Wrong date", "Have it corrected now.", photo = false)
            add(z, "p.cards", "Tyre and battery cards", "Separate warranty cards, where they are given.",
                "Given", "Comes later", "Refused", "Ask for them in writing.", photo = false, mayNotApply = true)
            add(z, "p.manual", "Manual and service book", "Both are there, with the free services and their dates.",
                "Both there", "Only digital", "Missing", "Ask for them before you leave.", photo = false)
            add(z, "p.puc", "Pollution certificate", "Ask what your state needs for a new vehicle, and when the first test is due.",
                "Explained", "Not sure", "Nobody could tell", "Ask at a test centre, and set a reminder.", photo = false, fuels = ENGINE)
            add(z, "p.roadside", "Roadside help", "Number, start date and years.",
                "Given, saved in phone", "Only the number", "Nothing given", "Ask for it before you leave.", photo = false)
            add(z, "p.note", "Delivery note", "Write every open point on it, keep a copy, and only then sign.",
                "Open points written, copy kept", "No copy yet", "Not allowed to write on it", "Do not sign. Send the points to the manager in writing.", quick = true, photo = false)
        }
    }

    val byId: Map<String, NewItem> = items.associateBy { it.id }

    /** Said on every result and in every PDF. */
    val neverCovered = listOf(
        "Faults that show only after weeks of use.",
        "The inside of the engine, gearbox and high-voltage battery.",
        "Faults of the airbags, ABS and most gearboxes, beyond their warning lights.",
        "Repairs that were done very well.",
        "Whether a paper is genuine. Check it on the official website.",
    )
}
