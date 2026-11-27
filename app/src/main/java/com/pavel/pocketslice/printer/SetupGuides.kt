package com.pavel.pocketslice.printer

/** Connection options and step-by-step setup guides for every printer in the profile library. */
object SetupGuides {

    data class Guide(val title: String, val steps: List<String>, val notes: List<String> = emptyList())

    /** Bambu models whose camera is the JPEG stream on port 6000 (supported in-app). */
    private val bambuJpegCamera = setOf("Bambu Lab A1", "Bambu Lab A1 mini", "Bambu Lab P1P", "Bambu Lab P1S")
    private val bambuSdCard = setOf("Bambu Lab A1", "Bambu Lab A1 mini", "Bambu Lab P1P", "Bambu Lab P1S",
        "Bambu Lab X1", "Bambu Lab X1 Carbon", "Bambu Lab X1E")

    fun hasInAppCamera(model: String) = model in bambuJpegCamera

    /** Connection types that make sense for a model, best first. */
    fun connectionsFor(vendor: String, model: String, gcodeFlavor: String): List<ConnType> {
        val m = model.lowercase()
        return when {
            vendor == "BBL" -> listOf(ConnType.BAMBU_LAN, ConnType.FILE_ONLY)
            vendor == "Elegoo" && m.contains("centauri") -> listOf(ConnType.FILE_ONLY)
            vendor == "Anycubic" && gcodeFlavor.equals("klipper", true) -> listOf(ConnType.FILE_ONLY, ConnType.MOONRAKER)
            vendor == "Custom" || vendor == "DIY" -> if (gcodeFlavor.equals("klipper", true))
                listOf(ConnType.MOONRAKER, ConnType.OCTOPRINT, ConnType.PRUSALINK, ConnType.FILE_ONLY)
                else listOf(ConnType.OCTOPRINT, ConnType.PRUSALINK, ConnType.MOONRAKER, ConnType.FILE_ONLY)
            vendor == "Prusa" -> listOf(ConnType.PRUSALINK, ConnType.OCTOPRINT, ConnType.FILE_ONLY)
            vendor == "Anker" -> listOf(ConnType.FILE_ONLY)
            isKlipper(vendor, m, gcodeFlavor) -> listOf(ConnType.MOONRAKER, ConnType.FILE_ONLY)
            m.contains("rrf") -> listOf(ConnType.FILE_ONLY)
            else -> listOf(ConnType.OCTOPRINT, ConnType.FILE_ONLY)
        }
    }

    private fun isKlipper(vendor: String, m: String, flavor: String): Boolean =
        flavor.equals("klipper", true) || vendor == "Voron" ||
            (vendor == "Creality" && (m.contains("k1") || m.contains("k2") || m.endsWith(" hi") || m.contains("cr-10 se") ||
                (m.contains("ender-3 v3") && !m.contains("v3 se")))) ||
            (vendor == "Elegoo" && m.contains("neptune 4")) ||
            (vendor == "Qidi" && (m.contains(" 3") || m.contains("q1") || m.contains(" 4"))) ||
            m.contains("klipper")

    fun guide(vendor: String, model: String, conn: ConnType): Guide = when (conn) {
        ConnType.BAMBU_LAN -> bambu(model)
        ConnType.MOONRAKER -> moonraker(vendor, model)
        ConnType.OCTOPRINT -> octoprint(model)
        ConnType.PRUSALINK -> prusaLink(model)
        ConnType.FILE_ONLY -> fileOnly(vendor, model)
    }

    // ----------------------------------------------------------------- Bambu

    private fun bambu(model: String): Guide {
        val small = model == "Bambu Lab P1P"
        val steps = buildList {
            add("Connect the printer to the same Wi-Fi as your phone (printer screen → Settings → WLAN).")
            if (model in bambuSdCard) add("Insert a microSD card. The $model stores files you send over LAN on it.")
            add(if (small) "On the printer's screen open Settings → Network and note the IP address and the Access Code."
                else "On the printer's screen open Settings → Network (WLAN). Note the IP address and the Access Code shown there.")
            add("Find the serial number under Settings → Device (also printed on the sticker on the back of the printer).")
            add("Easiest: tap \"Search network\" below and pick your printer; it fills in the IP and serial for you. Then type the Access Code.")
            add("Choose how you want to work:\n" +
                "• Send only: works with the default (cloud) mode. The app uploads the file and you start it on the printer's screen. Status and camera work too.\n" +
                "• Full control from the phone: on the printer turn ON \"LAN Only Mode\", then \"Developer Mode\" (same Network screen). " +
                "This lets the app start, pause and stop prints, but Bambu Handy and cloud printing stop working while it's on.")
            if (model in bambuJpegCamera) add("Optional, for the camera: turn on \"LAN Mode Liveview\" in the printer's settings.")
        }
        val notes = buildList {
            add("The Access Code changes if you toggle LAN mode or reset the printer. Update it here if connecting stops working.")
            if (model !in bambuJpegCamera) add("Live camera for the $model isn't supported in the app yet (it uses an RTSP stream). Printing and status work.")
            if (model !in setOf("Bambu Lab A1", "Bambu Lab A1 mini"))
                add("Tested on the A1. Uploads use the same protocol on every Bambu printer, but report any problem with the $model.")
            if (model.contains("H2") || model.contains("X2") || model.contains("H3"))
                add("Multi-nozzle printers: PocketSlice currently slices with one filament on the main nozzle.")
        }
        return Guide("Connect your $model over LAN", steps, notes)
    }

    // ----------------------------------------------------------------- Klipper

    private fun moonraker(vendor: String, model: String): Guide {
        val m = model.lowercase()
        val prep: List<String> = when {
            vendor == "Creality" -> listOf(
                "Connect the $model to your Wi-Fi from its touch screen.",
                "Creality OS runs Klipper, but the stock firmware may not expose Moonraker. On the screen enable Root " +
                    "(Settings → Root account, wait the countdown and accept).",
                "From a computer, log in over SSH as root (password shown on the printer or creality_2023) and install " +
                    "Moonraker + Fluidd/Mainsail with the community \"Creality Helper Script\" (search GitHub for Guilouz Creality-Helper-Script).",
                "Check it works: open http://PRINTER_IP:4408 (Fluidd) or :4409 (Mainsail) in a browser.",
            )
            vendor == "Anycubic" -> listOf(
                "Stock Anycubic firmware doesn't offer Moonraker. Install the community Rinkhals firmware " +
                    "(search GitHub for jbatonnet/Rinkhals), which adds Moonraker and Mainsail/Fluidd.",
                "Check that http://PRINTER_IP opens Mainsail or Fluidd in a browser.",
            )
            vendor == "Elegoo" -> listOf(
                "Connect the $model to Wi-Fi or Ethernet from its touch screen (Settings → Network).",
                "The Neptune 4 series runs Klipper with Fluidd built in. Check that http://PRINTER_IP opens Fluidd in a browser.",
            )
            vendor == "Qidi" -> listOf(
                "Connect the $model to your network from the screen (Settings → Network).",
                "Qidi's Klipper firmware includes Moonraker and Fluidd. Check that http://PRINTER_IP:10088 opens Fluidd.",
            )
            vendor == "Voron" || m.contains("klipper") -> listOf(
                "Make sure your Klipper host (Raspberry Pi etc.) runs Moonraker with Mainsail or Fluidd, as in a standard install " +
                    "(MainsailOS, FluiddPI or KIAUH).",
                "Check that http://PRINTER_IP opens Mainsail/Fluidd from your phone's browser.",
            )
            else -> listOf("Make sure the printer runs Klipper with Moonraker and is on your network.")
        }
        return Guide("Connect your $model (Klipper / Moonraker)", prep + listOf(
            "In PocketSlice enter the printer's IP address. Moonraker's port 7125 is used automatically; " +
                "write IP:PORT if yours differs (e.g. 192.168.1.50:80).",
            "If Moonraker has [authorization] enabled, either add your network to trusted_clients in moonraker.conf " +
                "(e.g. 192.168.0.0/16) or create an API key (Mainsail → Settings → … → API key) and paste it below.",
            "Tap Test connection, then Save. Sliced files upload as .gcode and start printing right away.",
        ), listOf("PocketSlice sends plain G-code generated with the vendor's own profile. " +
            "Klipper macros such as PRINT_START come from the profile's start G-code."))
    }

    // ----------------------------------------------------------------- OctoPrint

    private fun octoprint(model: String) = Guide("Connect your $model through OctoPrint", listOf(
        "The $model has no built-in network printing. Plug it into a Raspberry Pi (or old PC/phone) running OctoPrint over USB.",
        "Set up OctoPrint (octoprint.org → OctoPi image) and finish its first-run wizard, including your printer's profile and bed size.",
        "In OctoPrint open Settings → Application Keys (or API), create a key named \"PocketSlice\" and copy it.",
        "In PocketSlice enter the OctoPrint address (e.g. 192.168.1.40 or octopi.local) and paste the API key.",
        "Tap Test connection, then Save. Files upload to OctoPrint and start printing right away.",
    ), listOf("If you'd rather not run OctoPrint, choose \"No network\" and copy the G-code to the printer's SD card."))

    // ----------------------------------------------------------------- PrusaLink

    private fun prusaLink(model: String): Guide {
        val mk3 = model.contains("MK3S")
        val steps = if (mk3) listOf(
            "The MK3S needs a Raspberry Pi Zero 2 W on its Einsy board running the PrusaLink image (help.prusa3d.com → PrusaLink for MK3).",
            "Open the PrusaLink web page on your computer and finish its wizard. Note the username and password it creates.",
            "In PocketSlice enter the PrusaLink IP address, username and password (older versions: the API key instead).",
            "Tap Test connection, then Save.",
        ) else listOf(
            "Update the $model to the latest firmware (5.x or newer) and connect it to your network " +
                "(LAN cable or Wi-Fi module: Settings → Network).",
            "On the printer go to Settings → Network → PrusaLink and turn it on. Note the IP address, username (usually \"maker\") and password shown.",
            "In PocketSlice enter the IP address, username and password.",
            "Tap Test connection, then Save. Files go to the USB drive in the printer and start printing.",
        )
        return Guide("Connect your $model with PrusaLink", steps,
            listOf("A USB drive must be inserted in the printer; PrusaLink stores uploads on it."))
    }

    // ----------------------------------------------------------------- file only

    private fun fileOnly(vendor: String, model: String): Guide {
        val why = when {
            vendor == "Elegoo" && model.contains("Centauri", true) ->
                "The $model uses Elegoo's own network protocol (SDCP), which PocketSlice can't send to yet. Direct sending is planned."
            vendor == "Anycubic" && Regex("Kobra (2|3|S1)").containsMatchIn(model) ->
                "The $model has no open local network API with its stock firmware. If you've installed the " +
                    "community Rinkhals firmware, choose Klipper / Moonraker instead."
            vendor == "Anycubic" -> "The $model has no network printing, so the file goes on an SD card or USB stick."
            vendor == "Anker" -> "AnkerMake printers have no open local network API, so PocketSlice can't send to them directly."
            vendor == "BBL" -> "Use this if you don't want to give PocketSlice network access to the printer."
            else -> "Use this if the printer isn't networked."
        }
        val media = when (vendor) {
            "BBL" -> "microSD card"
            "Prusa" -> "USB drive (MK4, CORE One, XL, MINI) or SD card (MK3S)"
            else -> "SD card or USB stick (whichever your printer reads)"
        }
        val ext = if (vendor == "BBL") ".gcode.3mf" else ".gcode"
        return Guide("Print on your $model from a file", listOf(
            why,
            "Slice your plate, open Preview and tap Export. Save the $ext file to your phone.",
            "Copy it to a $media. Many phones can write to a USB-C card reader or OTG stick directly.",
            "Insert the card into the printer and start the file from its screen.",
        ))
    }
}
