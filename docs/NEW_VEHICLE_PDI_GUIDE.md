# New vehicle check (PDI): research and guide content

Researched 24 December 2026, for India. The app's **New vehicle check** (More > New vehicle check) is built from this guide.
The app groups the checks by where you stand; this guide groups them by subject. The exact wording in the app is in
`newvehicle/NewChecklist.kt` (English) and `NewChecklistHindi.kt` (Hindi).

PDI means pre-delivery inspection: checking the exact vehicle allotted to you before you accept it.
The dealer does its own PDI. This one is yours.

**How to read it**

- **STOP** marks a problem serious enough to refuse the vehicle until it is explained in writing or replaced.
- Numbers like [1] point to the sources at the end. Checks without a number are common workshop practice that I
  added. They have not been confirmed by a source, so a mechanic should read them before release.
- Figures marked *rule of thumb* are suggestions, not a legal or manufacturer limit.

## The five rules

1. **Inspect before registration and before the final payment.** Once the vehicle is registered in your name,
   rejecting it is much harder. [1]
2. **Inspect the exact vehicle allotted to you**, by its VIN, not a display vehicle. [1]
3. **Go in daylight, with the vehicle washed and dry**, before accessories are fitted. [1]
4. **Allow 1 to 2 hours.** Do not go on the delivery day, when everyone is in a hurry. [1][2]
5. **Sign nothing until every problem is fixed or written down by the dealer.** Spoken promises are hard to enforce. [2]

**Take with you:** booking form and price quote, phone with free storage, torch, tyre pressure gauge, soft cloth, USB cable, a
second person, and an OBD adapter if you have one.

---

## Stage 1: Before you go

| Check | How | Good | If not |
| --- | --- | --- | --- |
| Inspection allowed | Ask in writing (a message is enough) to see the vehicle at the stockyard before registration | Dealer agrees and gives a time | Ask the manager, then the maker's customer care. Hold the final payment |
| VIN given in advance | Ask for the VIN of the allotted vehicle | You have it before the visit | You cannot tell whether the vehicle was swapped |
| Booking details | Read model, variant, colour, fuel, gearbox, promised accessories, discounts and delivery date | All in writing | Get missing promises added now |
| Variant features | Save the maker's official feature list for your variant | List on your phone | You may miss a missing feature |
| Price breakdown | Ask for each charge on its own line: ex-showroom, road tax, registration, insurance, accessories, extended warranty | Every charge is clear | Question "handling" or "logistics" charges. Courts have repeatedly treated them as improper [3] |
| Insurance choice | Compare the dealer's quote with others | You choose freely | A dealer selling insurance may not force one insurer on you [4] |
| Accessories | Tell the dealer to fit nothing yet | Vehicle is untouched | Fitting can hide or cause damage |
| Electric: home wiring and earthing | Have an electrician test the earthing, cable and load **before** the charger team visits [19] | Tested and good | Weak earthing often delays the installation. Have it corrected first |

## Stage 2: Identity and age

| Check | How | Good | If not |
| --- | --- | --- | --- |
| **STOP** VIN / chassis number | Compare the number on the vehicle with the invoice and insurance proposal [1][5] | Exactly the same everywhere | Do not accept. Wrong papers or the wrong vehicle |
| **STOP** Engine or motor number | Compare in the same way | Same | Do not accept |
| Month and year made | Read the maker's plate. Ask the dealer to decode the VIN and write the date down [1] | Recent, and as promised | *Rule of thumb:* over 3 months old, ask why and check battery and tyres closely. Last year's stock should have a discount |
| **STOP** Model, variant, colour, fuel, gearbox | Compare with the booking form [1] | All match | Do not accept a different variant |
| **STOP** Odometer | Photograph it with the ignition on | Two digits is normal [5] | 100 km or more needs a written explanation [5]. It may have been a demo vehicle or driven between cities |
| Signs of earlier use | Look for worn pedals, dirty mats, scratches at the ignition, a used seat, paired phones or saved trips in the screen | None | Ask directly whether it was a test-drive or display vehicle |

> **Where to find the VIN:** pillar behind the driver's door, under the bonnet, and on a two-wheeler the steering neck [20]. Also
> often the lower corner of the windscreen, or the floor under or beside a front seat. These last two came from a review of this guide
> and were not confirmed by a source. The place differs by model, and the app says so.

> **VIN dates:** the 10th character normally gives the *model year*, and the month sits in a different place for each maker. Our
> sources disagreed on some makers [6]. The app should not calculate the month until this is checked for each maker.

## Stage 3: Outside

| Check | How | Good | If not |
| --- | --- | --- | --- |
| **STOP** Repainted panels | Look along each panel at a low angle with a torch. Look for a different shade, rough surface, or paint on rubber seals | Same everywhere | Can mean repaired damage. Ask for another vehicle [5] |
| Paint thickness (optional, "Pro") | With a paint gauge: measure the roof first as a reference, then several points on every metal panel | Nearly the same everywhere. Factory paint is often about 90 to 180 µm | A much higher panel suggests repainting (often over 200 µm) or filler (often over 300 µm) [21]. The difference between panels says more than one number. Film raises the reading, and plastic bumpers cannot be measured |
| **STOP** Accident signs | Look at bonnet, wing and door bolts, weld lines, and under the boot floor | Bolts untouched, factory welds | Refuse. Dealers have been ordered to refund repaired cars sold as new [7] |
| Scratches, dents, chips | Every panel, roof, bumpers, door edges, mirrors | None | Photograph and have it written down |
| Panel gaps | Compare left and right around bonnet, doors, boot, lamps | Even | Ask for adjustment. Clearly uneven can mean damage |
| Glass | Chips, cracks, scratches. Compare the maker and date marks on every pane | Clear, marks agree | Ask why one was replaced |
| Rear glass heating lines | Follow every thin line across the glass. Pulling off storage stickers can break them | Every line whole | The glass will not clear there. Repair or replace |
| Lamps | Cracks, moisture inside, loose fitting | Dry and firm | Ask for replacement |
| Doors, bonnet, boot, fuel flap | Open and close each one, including the child locks | Close easily, line up | Ask for adjustment |
| Rubber seals | Follow every door, window and boot seal | No tears or gaps | Will leak in rain. Replace |
| **STOP** Rust | Door bottoms, hinges, underbody edges, bolts, exhaust joints | None. A light film on brake discs is normal | Refuse body rust on a new vehicle |
| Underbody | Look from the front, side and rear with a torch | No scrapes, dents or drips | Transport damage. Ask for a lift inspection |
| Badges, trims, rails, wipers, mud flaps, aerial | Compare with the feature list | All present and firm | Write down what is missing |

## Stage 4: Wheels, tyres and brakes

| Check | How | Good | If not |
| --- | --- | --- | --- |
| Tyre date | Last four digits after DOT: 3526 means week 35 of 2026 [8]. It may be only on the inner side | Close to the vehicle's own date, and similar on all tyres | *Rule of thumb:* over 6 months older than the vehicle, ask for a change |
| Size and make | Compare with the door-frame label or manual | All match | Ask for the correct tyres |
| Damage | Cuts, bulges, cracks, flat spots, missing valve caps | None | Replace before delivery |
| Pressure | Measure cold, compare with the label | As on the label | Showroom tyres are often over-inflated for storage. Have it corrected |
| Wheels | Look for scratches, dents, missing caps. Count the nuts | Clean and complete | Write it down |
| Spare wheel | Check date, size, condition and pressure. Some vehicles have a repair kit instead | Good | Replace, or ask for the kit |
| Tools | Jack, handle, wheel spanner, towing hook, warning triangle, wheel-lock key | All there | Write it down |
| Brake discs | Look through the wheels | Smooth. Light rust goes after a few stops | Deep rust or grooves means long storage |

## Stage 5: Under the bonnet, engine cold

| Check | How | Good | If not |
| --- | --- | --- | --- |
| Engine oil | Dipstick, on level ground | Between MIN and MAX, clean [1][2] | Ask why it is low. Do not just let them top it up |
| Coolant | Read the tank from outside. Never open it hot | Between the marks | Look for a leak |
| Brake fluid | Read the tank from outside | Between the marks | Low can mean a leak. **STOP** until found |
| Washer fluid | Look, then use the washers | Works | Fill it |
| **STOP** Leaks | Look under the engine before starting and after 5 minutes running [2] | Dry. Clear water from the AC is normal | Refuse until found and fixed in writing |
| Battery | Look at the terminals and the date or code on the case | Clean, tight, recent | Ask for a battery test |
| Battery voltage | Measure after at least 30 minutes at rest | About 12.6 V [9] | About 12.4 V is partly charged [9]. Have it charged and tested again |
| Wiring, hoses, belts | Loose plugs, rubbing cables, tape, chewed wires | Factory-neat | Rats can damage cars in storage. Ask for a written repair |

## Stage 6: Cabin and electrics

Press every switch once. Compare with the feature list for your variant.

| Check | How | Good | If not |
| --- | --- | --- | --- |
| **STOP** Water signs | Lift mats, feel the carpet, look under seats and in the spare-wheel well [5] | Dry, no smell, no silt | Possible flood or leak. Refuse |
| **STOP** Warning lights | Ignition on: airbag, ABS and engine lights come on. Start: they go out | On, then off | Refuse until diagnosed and fixed |
| Seats and trim | Stains, tears, loose pieces, scratches, roof lining | Clean | Write it down |
| Seat movement | Slide, recline, height, headrests, folding, heating, ventilation, memory | All work | Repair before delivery |
| Seat belts | Pull out, let return, pull sharply. Try every seat and its reminder | Lock and return | Repair before anyone sits there |
| Child-seat points | Find the ISOFIX and top-tether points, if listed | Present | Compare with the variant |
| Windows and locks | Every window from its own switch and the driver's, one-touch, lock, child window lock | All work | Repair |
| Anti-pinch | One-touch windows and sunroof: hold a **rolled towel** in the closing gap, never a hand | Stops and goes back | Dangerous for children. Repair before delivery |
| Keyless entry | Key in your pocket: touch every door handle with a sensor. Then take the key far away and try again | Opens only with the key | Repair before delivery |
| Steering lock and immobiliser | Ignition off, key out: turn the wheel until it locks (some newer cars have no such lock). The key symbol must go out on starting | Locks, symbol goes out | Ask for a diagnosis |
| Keys | Try both keys: lock, unlock, boot, start, and the hidden metal key | Both fully work | Do not leave with one key |
| Mirrors | Adjust, fold, demist, day/night | All work | Repair |
| Steering | Height and reach, horn, every button | All work | Repair |
| Lights | Low, high, fog, day lamps, indicators, hazard, brake, reverse, number plate, cabin, boot. One person watches outside | All work | Repair |
| Wipers | All speeds, front and rear, rain sensor | Clean sweep, no noise | Replace blades |
| Air conditioning | Coldest setting, all fan speeds and vents, including rear | Cold in 2 to 3 minutes [2], no smell | Ask for a pressure and leak test |
| Heater and demister | Warm air at the windscreen, rear glass heating | Works | Repair |
| Screen and sound | Touch, radio, every speaker, Bluetooth call, Android Auto, CarPlay, navigation | All work | Ask for an update or replacement |
| Charging points | Every USB, 12 V socket and wireless pad, with your phone | All charge | Repair |
| Camera and sensors | Reverse, 360 view, front and rear sensors | Clear, no false beeps | Repair |
| Sunroof | Open, tilt, close, shade | Smooth and quiet | Check the drains and seal |
| Driver assistance (ADAS) | No warning shown. Camera and radar areas clean and undamaged [1] | Ready | Ask for calibration and written proof |
| Head-up display | Change height and brightness, compare its speed with the dashboard | Clear and correct | Adjust or repair |
| Connected-car eSIM | Look for network and activation in the car's menu | Active | Ask for a written date. The app and emergency call may not work until then |
| Connected-car app | Pair it, then try lock and location | Works in **your** account | Ask the dealer to remove any other account |
| Clock, trip meter, service reminder | Look through the menus | Correct, no overdue service | Reset before delivery |

## Stage 7: OBD engine test

No other PDI guide I read includes this step, so it is what makes ours different. **Ask the dealer before plugging anything in.** The vehicle is not yours yet,
and a refusal is not proof of a fault.

### Fault scan: ignition on, engine off

| Check | App reading | Good | If not |
| --- | --- | --- | --- |
| VIN stored in the car | Vehicle information | Same as the plate and invoice | **STOP** if it differs. Ask for an explanation |
| Fault codes | Stored, pending, permanent | None | Ask for a written diagnosis. Do not let them only clear it |
| Distance with warning light on | `Distance With MIL On` | 0 km | The light has been on before. Ask why |
| Distance since codes cleared | `Distance Since Codes Cleared` | Close to the odometer | Much lower: codes were cleared recently. It can be normal PDI work, so ask |
| Odometer in the computer | `Odometer`, newer cars only | Same as the dashboard | Ask for a written explanation |
| Emission self-tests | Readiness monitors | May be unfinished on a car with very few km. **Not a fault** | Check again after about 100 km (*rule of thumb*) |

### Tests in which the app measures

The buyer follows the instructions on the screen; the app measures and judges. The limits are the ones of the used-car check and are
*rules of thumb*, not a maker's figures. The engine test comes first, before the drive, because only a cold engine shows starting trouble.

| Test | What the buyer does | What the app measures | For |
| --- | --- | --- | --- |
| Accelerator sensor | Engine off, ignition on. Presses the pedal slowly down and up, twice | Jumps and dead spots in the signal | Petrol, diesel, CNG |
| Engine test | Starts the cold engine and leaves it idling until warm, about 10 minutes | Whether the engine was really cold, battery at rest (good from 12.4 V) and while starting (good from 10.0 V), charging, temperature, evenness of the idle, fuel correction (up to 10%), misfire counters, the app's own warnings | Petrol, diesel, CNG. No fuel correction or misfires on a diesel |
| Catalyst and oxygen sensors | Holds 2,500 rpm for half a minute, warm and parked | Front sensor swings, rear one stays steady | Petrol, CNG |
| Petrol and gas compared | One minute of idle on each fuel | Difference in fuel correction | CNG |
| Measured drive | Drives at least 3 km and once 40 km/h, without full acceleration | Temperature, warnings, clutch slip (manual), fuel, turbo and EGR pressures where reported, and new codes in a second scan | All cars |

- An engine above 110 °C is a **STOP** problem.
- Hybrid and electric cars get only the scan and the drive. They start and stop their engine by themselves, and with the ignition on they could drive off.
- A start that a slow adapter missed, a drive that was too short, or a test that ended early is "not checked", never good.
- Values a car does not report are shown as not available and do not count in the result.

**The app must say:** it cannot read airbag, ABS or most gearbox faults, cannot see paint, body or tyre problems, and a clean scan
does not prove that the vehicle is undamaged. Many electric cars report very little.

## Stage 8: Start and short drive

Ask for a short drive before registration [1]. The dealer must arrange how it is done legally: a trade plate and insurance, or its own yard.
Otherwise drive slowly in the yard.

| Check | How | Good | If not |
| --- | --- | --- | --- |
| Cold start | Ask that it is not warmed up before you come | Starts at once | Check battery, then ask for a diagnosis |
| **STOP** Engine sound | Listen at idle with bonnet open and closed | Smooth | Knocking or grinding: refuse |
| Exhaust | Watch at start and when warm | Little white vapour when cold only | Blue or black smoke: refuse |
| Clutch and gears | Every gear and reverse. Automatic: P, R, N, D and paddles | Smooth | Ask for a diagnosis |
| **STOP** Brakes | Gentle, then firm, at low speed in a safe place | Straight, firm pedal | Refuse |
| Steering | Turn fully both ways. Hold lightly on a straight, flat road | No noise, runs straight, wheel centred | Ask for alignment |
| Suspension | Slowly over a rough patch | No knocks | Ask for a check on a lift |
| Handbrake | Hold on a slope, auto-hold too | Holds | Adjust |
| Cabin noise | Radio off, windows closed | No rattles | Write down where |
| After the drive | Look again for leaks, smells and warning lights | None | Do not accept yet |

## Stage 9: Extra checks by type

### Electric

| Check | How | Good | If not |
| --- | --- | --- | --- |
| Battery health (SoH) | Ask for the official report | Very close to 100% [10] | Ask for a written explanation |
| Charging port and cable | Look for damage. Test lock and release [10] | Clean, locks | Replace |
| Manual release of the charge port | Ask where it is and have it shown, only as the manual says | Shown and works | It frees a stuck plug when the lock fails. Get the manual page |
| V2L adapter | If the variant can power other devices, find the adapter and run a small device | Included and works | Compare with the feature list |
| AC charging | Plug in for several minutes | Starts at once, steady [10] | Do not accept until it charges |
| DC fast charging | Try it, if possible | Starts and holds | Ask for a written test result |
| Charger supplied | Compare type, power and serial number with the invoice [1] | Matches, new | Write it down |
| Home charger | Who installs, by when, at what cost, and what load your home has | In writing | Settle before delivery |
| Range shown | Compare with charge level and the claimed range | Reasonable. Claimed range is rarely met on real roads | Large gap: ask for a check |
| Regenerative braking | Try every level | Smooth | Diagnosis |
| Software | Ask for the version and pending updates [10] | Up to date | Update before delivery |
| 12 V battery | EVs have one too. Test it | Good | Replace |
| Battery warranty | Years, km, health limit, what cancels it | In writing | Get it before paying |
| Emergency | Ask for the towing method and roadside number | Explained | Ask again |

### Hybrid
Do both the engine and electric checks. Also check that the change between engine and motor is smooth, that the hybrid battery's air vent is
clear, and that its warranty is written separately.

### Factory CNG
Check that the registration papers say CNG, the cylinder number matches its certificate and the test date is valid, both fuels work and change over smoothly,
there is no gas smell (**STOP**), and the filling valve and cap are fitted. Ask whether a dealer-fitted kit affects the maker's warranty.

### Diesel
Ask how the particulate filter cleans itself and whether your daily trips are long enough. If AdBlue is used, check the level and where to fill it.

### Motorcycle or scooter

| Check | How | Good | If not |
| --- | --- | --- | --- |
| **STOP** Numbers | Frame and engine or motor number against the papers [11] | Same | Do not accept |
| Odometer | Photograph it | A few km only [11] | Ask why |
| Paint and panels | Tank, panels, underside, exhaust [11] | No marks or gaps | Write it down |
| Tyres | Date, cuts, pressure [11] | Recent, correct pressure | Replace or correct |
| Brakes | Lever and pedal feel, wheel spins freely, ABS light goes out after moving | Firm, no rubbing | **STOP** |
| Chain or belt | Tension and lubrication | Correct | Adjust |
| Steering | Turn fully both ways, cables not pulled | Free | Adjust |
| Suspension | Press front and rear, look for oil | Smooth, dry | Repair |
| Fluids | Oil, brake fluid, coolant if fitted [11] | Right level | Find the leak |
| Electrics | Self-start, all lamps, horn, screen, side-stand cut-off, USB [11] | All work | Repair |
| Bolts | Axles, handlebar, brakes, mirrors, stand | Tight | Dealer must tighten |
| Kit | Tool kit, two keys, mirrors, saree guard, footrests | All there | Write it down |
| Helmets | Ask what is included | ISI-marked | A rule for two helmets with each new two-wheeler was proposed. **Reports conflict on whether it is in force** [12] |
| Electric scooter | Charger, battery lock, removable battery, app, range, warranty | All work | As for electric cars |

## Stage 10: Papers and money

| Check | Good | If not |
| --- | --- | --- |
| Final tax invoice | Your name, address, VIN, engine number, variant, colour, every charge and discount correct | Correct before registration |
| Receipts | One for every payment, including the booking amount. Pay the dealership's account, never a person's | Do not pay without one |
| Form 20 | Registration application, filled in correctly. **Never sign it blank** | Correct it |
| Form 21 | Dealer's sale certificate [3] | Ask |
| Form 22 | Maker's roadworthiness certificate [3] | Ask |
| Registration | Number issued, or valid temporary registration. A dealer may not hand over a vehicle without one of them [13] | Do not drive it |
| Number plate (HSRP) | Fitted by the dealer. New vehicles come with it [14] | Question a separate charge |
| FASTag (four-wheelers) | Fitted by the maker or dealer [15], working, in your name and number | Fix before the first toll |
| Insurance | **Active before you drive.** Name, VIN, engine number, value (IDV), add-ons and nominee correct | Do not drive |
| Loan | Amount, rate, months and fees as agreed | Do not sign |
| Lender in the registration (hypothecation) | Bank named correctly in the registration application. **Form 34** is titled as the form for adding a lender *after* registration [22]: if you are given one, read it and never sign it blank | Correct it before registration, and check the registration record at delivery |
| Tax collected (TCS) | 1% on vehicles above ₹10 lakh, shown on the invoice. It can be claimed in your income tax return [16] | Check that your PAN is correct |
| Warranty | Start date is the delivery date, stamped. Extended warranty certificate is from the maker | Correct it |
| Tyre and battery warranty | Separate cards where given | Ask |
| Manual and service booklet | Present. Free services and dates written | Ask |
| Pollution certificate | Ask what applies to a new vehicle in your state and when the first test is due | Get it in writing |
| Dealer's PDI sheet | Completed, signed, with your VIN | Ask for a copy |
| Roadside help | Number and validity | Ask |

## Stage 11: Delivery day

1. Check the VIN again. It must be the vehicle you inspected.
2. Walk around again. Scratches can happen during washing, fitting of accessories and transport.
3. Check that every written repair is done, and every accessory is the promised brand and works.
4. Photograph all sides, the odometer, VIN plate, tyres and papers.
5. Count: two keys, papers, tools, spare wheel, mats, charger or cables.
6. Check fuel or charge. New vehicles are often handed over nearly empty.
7. Ask for a demonstration: lights, screen, cruise control, driver assistance, spare wheel, emergency start.
8. Remove protective plastic from the seats, especially if it covers side airbags.
9. Avoid thick seat covers over side airbags, and any accessory that needs wires to be cut. It can affect the warranty.
10. Sign the delivery note only now. Write any open problem on it and keep a copy.

## If something is wrong

| Type | Examples | What to do |
| --- | --- | --- |
| Small | Light scratch, missing mat, low washer fluid | Have it written down with a date for repair |
| Medium | Faulty switch, old tyre, weak battery, rattle | Repair or replace **before** registration |
| Serious | Any **STOP** item | Refuse this vehicle. Ask in writing for another one or a refund |

**Steps:** photograph it, tell the sales manager in writing with the VIN, write to the maker's customer care, then call the
National Consumer Helpline on **1915** or 1800-11-4000 [17]. The helpline helps to settle the matter but is not a court. After that, a formal case can be filed with the consumer commission.

**Message to copy**

> I inspected vehicle VIN ________ on ________ at ________. I found: ________. Photos are attached. Please do not register this
> vehicle in my name until this is resolved. Please confirm in writing by ________ whether you will repair it, provide another
> vehicle, or refund my payment.

## After delivery

- **First day:** save the policy, invoice and roadside number on your phone. Correct tyre pressure if needed.
- **First week:** look under the parked vehicle for leaks. Check oil and coolant. Test everything in rain or a wash.
- **First 1,000 km:** the owner's manual comes first. Hyundai's says not to race the engine, to avoid sudden acceleration, and not to tow for
  the first 2,000 km [18]. Common advice is also to vary the speed and avoid very long idling.
- **First service:** go by date or km, whichever comes first. Report every rattle and get a job card.
- **Registration certificate:** check name, address, numbers, fuel and loan details when it arrives.
- **App:** save the first scan as the car's healthy starting point for later comparison.

---

## 10-minute version

For someone already at the dealer: VIN and engine number, date made, odometer, paint under a torch, tyre dates, leaks, damp carpet, warning
lights, AC and all switches, both keys, invoice and insurance details. Sign last.

## How the app does it

- A **New vehicle check** next to the used-car check, using the same good / attention / problem answers, photos and PDF.
- First question: car or two-wheeler, then petrol, diesel, CNG, hybrid or electric. Only the matching checks are shown.
- Then equipment: sunroof, driver assistance, 360° camera, connected app, wireless charger, head-up display. What the variant does not have stays hidden.
- The checks follow the walk: Front, Right, Rear, Left, Cabin, Under the bonnet, OBD engine test, Start and drive, then charging and papers.
- A drawing shows where the VIN usually is.
- Two visits: **before registration** and **delivery day**, with open problems carried from the first to the second.
- Result: *Accept*, *Accept after written repairs* or *Do not accept*. Any **STOP** problem gives the last one. No score, since a high
  score could hide one serious fault.
- "Send to dealer" fills in the message above with the problems and photos. The user reads it and picks the app to send it with.
- The PDF prints date, time and VIN on every photo. The time comes from the phone's clock and the VIN is typed in, so it is a record, not proof against editing.
- A card at the top of the check opens the scan and the engine tests, and shows which are done. With the demo car every test can be tried without a car.
- The scan and test buttons appear only after the limits of a scan were shown and accepted. A refusal by the dealer is written as "not done", never as a fault.
- STOP checks and 80% of all needed checks must be done before the app says anything positive. Unchecked never counts as good.
- Works offline, in English and Hindi, with the 10-minute version as an option.

## Needs checking before release

- A mechanic should read all checks, especially those without a source and the *rule of thumb* figures.
- The two-helmet rule, state rules on papers, and the exact legal wording for Forms 20 to 22, FASTag and TCS.
- VIN month codes for each maker.
- The Hindi wording, by a native speaker.
- How the lender is entered in Form 20 in practice, and the full text of Form 34 (only its title was seen).
- The scan and every engine test on a real new car. So far they ran only on the simulated cars of the demo mode.
- Team-BHP's well-known PDI list could not be opened (access refused), so it was not used. Compare against it by hand.

## Sources

Sources 1, 2, 5, 10 and 11 were opened and read. The others were seen only as search summaries, so open them before publishing any legal claim.

1. Spinny, [How to perform a PDI of a car](https://www.spinny.com/blog/how-to-perform-a-pre-delivery-inspection-pdi-of-a-car/)
2. Telangana Today, [What a new car PDI should cover](https://telanganatoday.com/what-a-new-car-pdi-should-cover-and-why-the-pre-delivery-inspection-checklist-matters-more-than-you-think)
3. Forms: [Odisha transport notice](https://odishatransport.gov.in/Application/uploadDocuments/Notification/document_0_1620127275.PDF), [Cars24](https://www.cars24.com/article/new-vehicle-registration-how-to-register-a-new-vehicle). Handling charges: [Car Blog India](https://www.carblogindia.com/govt-take-action-car-dealers-handling-charges/), [Rushlane](https://www.rushlane.com/tata-nexon-handling-charges-12198482.html)
4. Conventus Law, [Selling of insurance by automobile dealers](https://conventuslaw.com/report/india-forceful-selling-of-insurance-by-automobile-dealers-call-for-regulation)
5. Autocar India, [New car delivery checklist](https://www.autocarindia.com/auto-features/new-car-delivery-checklist-401679)
6. [Team-BHP VIN thread](https://www.team-bhp.com/forum/technical-stuff/28532-finding-vin-manufacturing-date-year-indian-cars-63.html), [V3Cars on Tata](https://www.v3cars.com/car-guide/how-to-decode-tata-vin-number-and-find-manufacturing-date), [V3Cars on Kia](https://www.v3cars.com/car-guide/how-to-find-kia-vehicle-manufacturing-date-with-vin-number)
7. Cartoq, [Refund ordered for a repaired Nexon sold as new](https://svb1.cartoq.com/car-life/dealership-fined-18-lakh-selling-crash-repaired-tata-nexon-bengaluru)
8. Pirelli, [Tyre DOT code](https://www.pirelli.com/tyres/en-gb/car/driving-and-tyre-tips/how-to-read/tyre-dot-code)
9. Kwik Fit, [Car battery voltage](https://www.kwik-fit.com/blog/what-voltage-should-a-car-battery-be), RAC, [Car battery voltage](https://www.rac.co.uk/drive/advice/car-maintenance/car-battery-voltage/)
10. Cars24, [PDI for electric cars](https://www.cars24.com/article/pre-delivery-inspection-for-electric-cars), EVFY, [Checklist for a new EV](https://www.evfy.in/blogs/the-ultimate-pre-delivery-checklist-for-your-new-ev)
11. BikeDekho, [Checks when buying a new two-wheeler](https://www.bikedekho.com/news/pre-delivery-checks-what-to-check-when-buying-a-new-two-wheeler-18115)
12. [Not final yet, per HelmetClean](https://helmetclean.in/two-helmets-with-new-bike-rule), [in force, per TechJugaad](https://techjugaad.in/india-two-helmet-rule-january-2026/)
13. [Kerala High Court judgment, November 2022](https://www.livelaw.in/pdf_upload/617-praicy-joseph-v-regional-transport-officer-23-nov-2022-446735.pdf), [Motor Vehicles Act, section 41](https://lawgist.in/motor-vehicles-act/41)
14. SCC Online, [Karnataka High Court on HSRP](https://www.scconline.com/blog/post/2023/09/26/high-security-registration-plate-scheme-stay-motor-vehicles-karnataka-hc-case-brief/)
15. [FASTag notification G.S.R. 1361(E), 2017](https://cgtransport.gov.in/GadgetPDF_File/02112017_Notification_no_G_S_R_1361E_dated_02_11_2017_regarding_Fitment_of_FASTag_0.pdf)
16. [Income Tax Department, TCS rates](https://www.incometaxindia.gov.in/w/tcs-rates), Business Today, [Claiming TCS on a car](https://www.businesstoday.in/personal-finance/tax/story/bought-a-car-above-rs-10-lakh-you-can-claim-tcs-refund-on-your-purchase-heres-how-531117-2026-05-12)
17. [National Consumer Helpline](https://consumerhelpline.gov.in/public/contact), [PIB](https://pib.gov.in/PressReleasePage.aspx?PRID=2179780)
18. Hyundai, [Vehicle run-in process](https://ownersmanual.hyundai.com/docview/webhelp/doc/8bf31204-4eb5-48f8-a3be-f1c555de698f/idbdea68f07b0.html) (may not be the India edition)
19. [EV.care on home charger installation](https://ev.care/blog/ev-home-charger-installation-guide-india), [Tata EV charging support](https://ev.tatamotors.com/charging-support.html)
20. [Zurich Kotak](https://www.zurichkotak.com/knowledge-center/car-insurance/chassis-number-vin-engine-number), [Spinny](https://www.spinny.com/blog/car-identifiers-how-to-find-vin-and-engine-number/), [HDFC ERGO](https://www.hdfcergo.com/blogs/car-insurance/how-to-find-chassis-number)
21. [carVertical](https://www.carvertical.com/en/blog/how-to-use-car-paint-thickness-gauge), [Engineer Fix](https://engineerfix.com/how-thick-is-the-paint-on-a-car/)
22. [Form 34, Puducherry transport department](https://transport.py.gov.in/sites/default/files/form_34.pdf), [Ujjivan bank](https://www.ujjivansfb.bank.in/banking-blogs/vehicle-loan/rto-form-34-add-car-loan-to-rc), [Policybazaar](https://www.policybazaar.com/rto/form-34/)
