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

        attribute "setpointMode", "string"
        attribute "homeMode", "string"
        attribute "heatingPowerRequest", "number"
        attribute "reachable", "string"
        attribute "batteryState", "string"
    }
}

def updateData(roomData, modulesList = [], String globalMode = null) {
    if (roomData.therm_measured_temperature != null) {
        sendEvent(name: "temperature", value: roomData.therm_measured_temperature, unit: "°C")
    }
    if (roomData.therm_setpoint_temperature != null) {
        sendEvent(name: "heatingSetpoint", value: roomData.therm_setpoint_temperature, unit: "°C")
    }
    if (roomData.therm_setpoint_mode != null) {
        sendEvent(name: "setpointMode", value: roomData.therm_setpoint_mode)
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

    if (modulesList) {
        // Check reachability across all modules in the room
        boolean allReachable = modulesList.every { it.reachable == true }
        sendEvent(name: "reachable", value: allReachable.toString())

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
    // Fallback if only text battery_state is provided
    switch (mod.battery_state) {
        case "full":
        case "high": return 100
        case "medium": return 50
        case "low": return 20
        case "very_low": return 5
        default: return null
    }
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
        sendEvent(name: "setpointMode", value: "manual")
        runIn(5, "refresh")
    }
}

def resumeSchedule() {
    def roomId = device.deviceNetworkId.replace("netatmo-room-", "")
    if (parent.resumeRoomSchedule(roomId)) {
        sendEvent(name: "setpointMode", value: "schedule")
        runIn(5, "refresh")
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

def refresh() {
    parent.pollHomeStatus()
}
