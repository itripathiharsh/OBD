# First real-car test

The app has only been tried in demo mode and with a simulated adapter. This test, done once by you, shows what
works on a real car. It needs about 20 minutes, the car, the ELM327 adapter and the phone. Nothing here changes
anything in the car: the app only reads, except step 9, which you can skip.

Write down what you see in each step (or take a screenshot). Where it says **Send**, that is what I need to fix
problems.

## Before you go

- [ ] Install the latest version (More → Settings → App updates → Check for updates).
- [ ] Bluetooth adapter: pair it once in Android's Bluetooth settings (PIN is usually 1234 or 0000).
- [ ] In Settings → Support, the log is cleared when the app restarts, so do the whole test in one go.

## In the car, engine off, ignition on

1. **Connect.** Connect screen → your adapter. Note how long it takes and any message.
   **Send:** a screenshot of Home after connecting, and of More → Adapter.
2. **Adapter check.** More → Adapter check → run the speed test.
   **Send:** the result screen (requests per second and the clone check). *This decides how smooth live data can be.*
3. **Vehicle.** Does Home show the right car and VIN? If not, note what it shows.
4. **Fault scan.** Diagnostics → Scan. Note the codes and the readiness monitors.
   If a garage scanner is handy, compare. **Send:** a screenshot.

## Engine running, parked

5. **Live data.** Live tab. Check engine speed, coolant and battery voltage against the car's own gauges.
   Note anything clearly wrong or missing.
6. **Cranking.** Disconnect, switch the engine off, connect again with ignition on, then start the engine.
   Does Electrical show a voltage dip at the start?

## Drive (10 minutes, any route)

7. **Trip.** Just drive with the phone connected; the app logs the trip by itself. Use the phone normally
   (maps, music) so the app runs in the background.
   - [ ] Notification "Logging a trip" stayed during the drive.
   - [ ] After stopping the engine, More → Trips shows the trip with distance close to the car's trip meter.
   **Send:** the trip report screenshot and the car's own trip-meter distance.
8. **Automatic start** (only if the car has Bluetooth audio or hands-free).
   Settings → Connecting → Start when the car starts → pick the car's Bluetooth.
   Switch the car off, wait 1 minute, switch it on. Without opening the app:
   - [ ] A notification "Connecting to your car…" then "Connected" appears within about a minute.
   - [ ] Switching the car off saves the trip and the notification goes away.
   On Xiaomi, Oppo, Vivo or Realme phones, allow Autostart for the app first if nothing happens.

9. **GPS route** (Settings → Connecting → Record the route, allow location first).
   - [ ] After a drive, the trip report shows the route shape and "Distance: car … GPS …".
   - [ ] On a road above 30 km/h for a few minutes, the speedometer line appears.
   **Send:** the Route card screenshot.
10a. **Gears** (manual cars). My Car → Gearbox → Manual. Drive normally, using every gear including a few seconds in 1st.
   - [ ] Driving coach → Gears shows all your gears within one or two drives, and the gear shown matches the one you are in.
   - [ ] The change-up speeds in "Your gears" look sensible for your car.
   - [ ] A deliberate early change up (e.g. 2nd to 3rd at 20 km/h, then accelerate) is marked "Too early".
   **Send:** screenshots of the Gears card and of "Your gears", and the trip report's Driver scores and Trip timeline.
10. **Adapter ability.** Connect screen → "What your adapter can do", after half a minute of live data.
   **Send:** a screenshot. It says whether the adapter is a clone and how many readings a second it manages.

## Optional

11. **USB adapter** (only if you have one and an OTG cable). Connect → USB devices → the adapter → Allow.
   - [ ] It connects. Note the chip and baud shown under the adapter name.
12. **Fuel log.** Fill to full twice, logging the odometer each time. The second fill shows real mileage.

13. **Clear codes** (only if a code is stored and you know its cause is fixed). Diagnostics → Clear.
   Note whether the codes come back on the next scan.

## Send back

- The screenshots above.
- Settings → Support → Show log → copy or screenshot the last lines, **right after any problem**.
- Car make, model, year, fuel (petrol / diesel / CNG) and the adapter's name as shown in Bluetooth.

## Results

Fill in after the test.

| Step | Works | Notes |
| --- | --- | --- |
| 1 Connect | | |
| 2 Adapter check | | |
| 3 Vehicle and VIN | | |
| 4 Fault scan | | |
| 5 Live data | | |
| 6 Cranking dip | | |
| 7 Trip logging | | |
| 8 Automatic start | | |
| 9 GPS route | | |
| 10 Adapter ability | | |
| 11 USB adapter | | |
| 12 Fuel log | | |
| 13 Clear codes | | |
