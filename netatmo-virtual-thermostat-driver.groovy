metadata {
    definition(name: "Netatmo Virtual Thermostat", namespace: "custom", author: "Damian Kosik") {
        capability "TemperatureMeasurement"
        capability "ThermostatHeatingSetpoint"
        capability "ThermostatOperatingState"
        capability "ContactSensor"
        capability "Battery"
        capability "Refresh"
        
        command "resumeSchedule"
        command "setModeSchedule"
        command "setModeAway"
        command "setModeFrostGuard"
        command "setSchedule", [[name: "Schedule Name or ID*", type: "STRING", description: "Exact schedule name (e.g. Weekend) or schedule ID"]]

        attribute "thermostatSetpoint", "number"
        attribute "setpointMode", "string"
        attribute "setpointEndTime", "string"
        attribute "setpointEndTimestamp", "number"
        attribute "anticipating", "string"
        attribute "homeMode", "string"
        attribute "activeSchedule", "string"
        attribute "heatingPowerRequest", "number"
        attribute "boilerStatus", "string"
        attribute "reachable", "string"
        attribute "relayReachable", "string"
        attribute "batteryState", "string"
        attribute "rfStrength", "number"
        attribute "rfDbm", "number"
        attribute "relayWifiStrength", "number"
        attribute "relayWifiDbm", "number"
    }
}

def updateData(roomData, modulesList = [], String globalMode = null, Map systemInfo = [:]) {
    if (roomData.therm_measured_temperature != null) {
        sendEvent(name: "temperature", value: roomData.therm_measured_temperature, unit: "°C")
    }
    if (roomData.therm_setpoint_temperature != null) {
        sendEvent(name: "heatingSetpoint", value: roomData.therm_setpoint_temperature, unit: "°C")
        sendEvent(name: "thermostatSetpoint", value: roomData.therm_setpoint_temperature, unit: "°C")
    }
    if (roomData.therm_setpoint_mode != null) {
        sendEvent(name: "setpointMode", value: roomData.therm_setpoint_mode)
    }

    // Manual / temporary setpoint expiration time (Unix timestamp in seconds)
    if (roomData.therm_setpoint_end_time != null && (roomData.therm_setpoint_end_time as Long) > 0) {
        long endTs = roomData.therm_setpoint_end_time as Long
        def formattedEnd = new Date(endTs * 1000L).format("yyyy-MM-dd HH:mm", location.timeZone)
        sendEvent(name: "setpointEndTimestamp", value: endTs)
        sendEvent(name: "setpointEndTime", value: formattedEnd)
    } else {
        sendEvent(name: "setpointEndTimestamp", value: 0)
        sendEvent(name: "setpointEndTime", value: "none")
    }

    // Auto-Adapt pre-heating flag
    if (roomData.anticipating != null) {
        sendEvent(name: "anticipating", value: roomData.anticipating.toString())
    } else {
        sendEvent(name: "anticipating", value: "false")
    }

    if (globalMode != null) {
        sendEvent(name: "homeMode", value: globalMode)
    }
    if (roomData.heating_power_request != null) {
        int powerReq = roomData.heating_power_request as Integer
        sendEvent(name: "heatingPowerRequest", value: powerReq, unit: "%")
        def state = powerReq > 0 ? "heating" : "idle"
        sendEvent(name: "thermostatOperatingState", value: state)
    }
    if (roomData.open_window != null) {
        def contactState = roomData.open_window ? "open" : "closed"
        sendEvent(name: "contact", value: contactState)
    }

    // System-wide attributes (boiler relay, Wi-Fi strength, active schedule)
    if (systemInfo.boilerStatus != null) {
        sendEvent(name: "boilerStatus", value: systemInfo.boilerStatus)
    }
    if (systemInfo.relayReachable != null) {
        sendEvent(name: "relayReachable", value: systemInfo.relayReachable)
    }
    if (systemInfo.activeSchedule != null) {
        sendEvent(name: "activeSchedule", value: systemInfo.activeSchedule)
    }
    if (systemInfo.wifiDbm != null) {
        int wifiDbm = systemInfo.wifiDbm as Integer
        sendEvent(name: "relayWifiDbm", value: wifiDbm, unit: "dBm")
        sendEvent(name: "relayWifiStrength", value: calculateWifiPercentage(wifiDbm), unit: "%")
    }

    if (modulesList) {
        // Check reachability across all modules in the room
        boolean allReachable = modulesList.every { it.reachable == true }
        sendEvent(name: "reachable", value: allReachable.toString())

        // Extract RF radio signal strength (lowest among room modules)
        def rfModules = modulesList.findAll { it.rf_strength != null }
        if (rfModules) {
            int lowestRf = rfModules.collect { it.rf_strength as Integer }.max()
            sendEvent(name: "rfDbm", value: lowestRf, unit: "dBm")
            sendEvent(name: "rfStrength", value: calculateRfPercentage(lowestRf), unit: "%")
        }

        // Extract battery info from battery-powered modules (e.g. NRV valves / NATherm1 thermostats)
        def batteryModules = modulesList.findAll { it.battery_level != null || it.battery_state != null }
        if (batteryModules) {
            def percentages = batteryModules.collect { mod -> calculateBatteryPercentage(mod) }.findAll { it != null }
            if (percentages) {
                sendEvent(name: "battery", value: percentages.min(), unit: "%")
            }
            
            def lowestStateMod = batteryModules.min { calculateBatteryPercentage(it) ?: 100 }
            if (lowestStateMod?.battery_state != null) {
                sendEvent(name: "batteryState", value: lowestStateMod.battery_state)
            }
        }
    }
}

private Integer calculateBatteryPercentage(mod) {
    // Netatmo NRV valves (2x AA) operate between ~2200 mV (empty) and ~3100 mV (full)
    if (mod.battery_level != null) {
        int mv = mod.battery_level as Integer
        int pct = Math.round(((mv - 2200) / 900.0) * 100)
        return Math.max(0, Math.min(100, pct))
    }
    switch (mod.battery_state) {
        case "full":
        case "high": return 100
        case "medium": return 50
        case "low": return 20
        case "very_low": return 5
        default: return null
    }
}

private Integer calculateRfPercentage(int rfVal) {
    // Netatmo RF signal scale: 90 = poor (0%), 60 = full (100%)
    int pct = Math.round(((90 - rfVal) / 30.0) * 100)
    return Math.max(0, Math.min(100, pct))
}

private Integer calculateWifiPercentage(int wifiVal) {
    // Netatmo Wi-Fi signal scale: 86 = bad (0%), 56 = good (100%)
    int pct = Math.round(((86 - wifiVal) / 30.0) * 100)
    return Math.max(0, Math.min(100, pct))
}

def setHeatingSetpoint(temperature) {
    def roomId = device.deviceNetworkId.replace("netatmo-room-", "")
    def targetTemp = temperature.toBigDecimal()
    
    // Netatmo accepts values in 0.5 degree increments (range 5 - 30°C)
    targetTemp = Math.round(targetTemp * 2) / 2.0
    if (targetTemp < 5.0) targetTemp = 5.0
    if (targetTemp > 30.0) targetTemp = 30.0

    log.debug "Sending new heating setpoint: ${targetTemp}°C for room ${roomId}"
    if (parent.setRoomThermpoint(roomId, targetTemp)) {
        sendEvent(name: "heatingSetpoint", value: targetTemp, unit: "°C")
        sendEvent(name: "thermostatSetpoint", value: targetTemp, unit: "°C")
        sendEvent(name: "setpointMode", value: "manual")
        runIn(10, "refresh")
    }
}

def resumeSchedule() {
    def roomId = device.deviceNetworkId.replace("netatmo-room-", "")
    if (parent.resumeRoomSchedule(roomId)) {
        sendEvent(name: "setpointMode", value: "schedule")
        sendEvent(name: "setpointEndTime", value: "none")
        sendEvent(name: "setpointEndTimestamp", value: 0)
        runIn(10, "refresh")
    }
}

def setModeSchedule() {
    parent.setGlobalThermMode("schedule")
}

def setModeAway() {
    parent.setGlobalThermMode("away")
}

def setModeFrostGuard() {
    parent.setGlobalThermMode("hg")
}

def setSchedule(String scheduleNameOrId) {
    parent.switchHomeSchedule(scheduleNameOrId)
}

def refresh() {
    parent.pollHomeStatus()
}
