import groovy.transform.Synchronized

definition(
    name: "Netatmo HomeStatus Integration",
    namespace: "custom",
    author: "Damian Kosik",
    description: "Netatmo API (homestatus + homesdata + control + modes + schedules + boiler + battery + webhooks) integration for Hubitat",
    category: "Convenience",
    iconUrl: "",
    iconX2Url: "",
    oauth: true
)

preferences {
    page(name: "mainPage")
}

def mainPage() {
    dynamicPage(name: "mainPage", title: "Netatmo Configuration", install: true, uninstall: true) {
        section("Netatmo API Credentials") {
            input "clientId", "text", title: "Client ID (from dev.netatmo.com)", required: true
            input "clientSecret", "password", title: "Client Secret (from dev.netatmo.com)", required: true
            input "homeId", "text", title: "Home ID", required: true
            input "pollInterval", "enum", title: "Fallback Polling Interval (minutes)", options: ["1", "5", "10", "15", "30"], defaultValue: "15"
            input "overrideHours", "number", title: "Manual Setpoint Duration (hours, 0 = permanent)", defaultValue: 3, range: "0..24"
            input "pruneDeletedRooms", "bool", title: "Automatically remove child devices for rooms deleted in Netatmo", defaultValue: false
        }
        
        if (clientId && clientSecret) {
            section("OAuth2 Authorization") {
                if (!state.accessToken) {
                    createAccessToken()
                }
                def callbackUrl = "${getHubUID()}/apps/${app.id}/oauth/callback?access_token=${state.accessToken}"
                def scopes = "read_thermostat%20write_thermostat%20read_station"
                def oauthUrl = "https://api.netatmo.com/oauth2/authorize?client_id=${clientId?.trim()}&redirect_uri=${URLEncoder.encode(getRedirectUrl(), 'UTF-8')}&scope=${scopes}&state=${URLEncoder.encode(callbackUrl, 'UTF-8')}"
                
                def statusText = state.refreshToken ? "Status: CONNECTED (click to refresh permissions)" : "Status: NOT CONNECTED (click to log in)"
                href(name: "authHref", title: "Connect to Netatmo Account", required: false, url: oauthUrl, description: statusText)
            }

            section("Netatmo Webhook URL (Instant Push Updates)") {
                if (!state.accessToken) {
                    createAccessToken()
                }
                def webhookUrl = "https://cloud.hubitat.com/api/${getHubUID()}/apps/${app.id}/webhook?access_token=${state.accessToken}"
                paragraph "Copy the URL below and paste it into the <b>Webhook URI</b> field in your app settings at <b>dev.netatmo.com</b>:"
                paragraph "<div style='background:#f4f4f4;color:#111;padding:10px;border-radius:5px;word-break:break-all;font-family:monospace;font-size:12px;'>${webhookUrl}</div>"
                if (state.lastWebhookTime) {
                    paragraph "Last Webhook received: <b>${state.lastWebhookTime}</b> (Event: <i>${state.lastWebhookEvent ?: 'unknown'}</i>)"
                }
            }

            if (state.authToken) {
                section("Global Home Heating Mode") {
                    paragraph "Current Home Mode: <b>${state.thermMode ?: 'unknown'}</b>"
                    input "btnModeSchedule", "button", title: "Set Mode: Schedule (Normal)"
                    input "btnModeAway", "button", title: "Set Mode: Away"
                    input "btnModeHg", "button", title: "Set Mode: Frost Guard (HG)"
                }

                if (state.schedules) {
                    section("Heating Schedules") {
                        def activeName = state.activeScheduleId ? (state.schedules[state.activeScheduleId] ?: state.activeScheduleId) : "unknown"
                        paragraph "Active Schedule: <b>${activeName}</b>"
                        input "selectedScheduleId", "enum", title: "Select Schedule to Activate", options: state.schedules, required: false
                        input "btnSwitchSchedule", "button", title: "Switch Active Schedule"
                    }
                }
            }
        } else {
            section("OAuth2 Authorization") {
                paragraph "Enter Client ID and Client Secret first, then click 'Done' or refresh the page to display the authorization and webhook URLs."
            }
        }
    }
}

def appButtonHandler(String btn) {
    switch (btn) {
        case "btnModeSchedule":
            setGlobalThermMode("schedule")
            break
        case "btnModeAway":
            setGlobalThermMode("away")
            break
        case "btnModeHg":
            setGlobalThermMode("hg")
            break
        case "btnSwitchSchedule":
            if (selectedScheduleId) {
                switchHomeSchedule(selectedScheduleId)
            } else {
                log.warn "No schedule selected in dropdown."
            }
            break
    }
}

mappings {
    path("/oauth/callback") { action: [GET: "oauthCallback"] }
    path("/webhook") { action: [POST: "webhookHandler", GET: "webhookVerifyHandler"] }
}

def getRedirectUrl() {
    return "https://cloud.hubitat.com/oauth/stateredirect"
}

def webhookVerifyHandler() {
    log.debug "Received GET verification request on Netatmo webhook endpoint"
    render status: 200, contentType: "text/plain", data: "OK"
}

def webhookHandler() {
    def payload = request.JSON
    log.debug "Received Netatmo Webhook payload: ${payload}"

    if (!payload) {
        render status: 200, contentType: "text/plain", data: "OK"
        return
    }

    // Filter events for our configured home_id (if provided in payload)
    def incomingHomeId = payload.home_id ?: payload.data?.home_id
    if (incomingHomeId && homeId?.trim() && incomingHomeId != homeId.trim()) {
        log.debug "Ignoring webhook for different home_id: ${incomingHomeId}"
        render status: 200, contentType: "text/plain", data: "OK"
        return
    }

    def eventType = payload.event_type ?: "push_event"
    state.lastWebhookTime = new Date().format("yyyy-MM-dd HH:mm:ss", location.timeZone)
    state.lastWebhookEvent = eventType
    log.info "Netatmo Webhook triggered (${eventType}) - refreshing home status immediately."

    // Refresh metadata too if schedule or topology might have changed
    if (eventType in ["schedule", "switch_schedule"]) {
        runIn(1, "fetchHomeMetadata")
    }
    runIn(1, "pollHomeStatus")

    render status: 200, contentType: "text/plain", data: "OK"
}

def oauthCallback() {
    def code = params.code
    if (!code) {
        log.error "Missing 'code' parameter in OAuth response"
        render contentType: "text/html", data: "<html><body><h3>Error: Missing authorization code.</h3></body></html>"
        return
    }

    def tokenParams = [
        uri: "https://api.netatmo.com/oauth2/token",
        body: [
            grant_type: "authorization_code",
            client_id: clientId?.trim(),
            client_secret: clientSecret?.trim(),
            code: code,
            redirect_uri: getRedirectUrl(),
            scope: "read_thermostat write_thermostat read_station"
        ]
    ]
    
    try {
        httpPost(tokenParams) { resp ->
            if (resp.status == 200) {
                state.authToken = resp.data.access_token
                state.refreshToken = resp.data.refresh_token
                state.lastTokenRefresh = now()
                log.info "Netatmo authorization (with write permissions) completed successfully!"
                fetchHomeMetadata()
            }
        }
        render contentType: "text/html", data: "<html><body><h3>Authorization successful! You can close this window and return to Hubitat.</h3></body></html>"
    } catch (e) {
        log.error "Error exchanging code for token: ${e}"
        render contentType: "text/html", data: "<html><body><h3>Authorization error: ${e.message}</h3></body></html>"
    }
}

@Synchronized
def refreshAccessToken() {
    if (!state.refreshToken) {
        log.warn "Missing refreshToken - re-authorization required in app settings."
        return false
    }

    // Prevent concurrent threads from reusing an already-rotated refresh_token
    if (state.authToken && state.lastTokenRefresh && (now() - (state.lastTokenRefresh as Long)) < 10000L) {
        log.debug "Access token was already refreshed within the last 10 seconds; reusing fresh token."
        return true
    }

    def tokenParams = [
        uri: "https://api.netatmo.com/oauth2/token",
        body: [
            grant_type: "refresh_token",
            refresh_token: state.refreshToken,
            client_id: clientId?.trim(),
            client_secret: clientSecret?.trim()
        ]
    ]
    
    try {
        httpPost(tokenParams) { resp ->
            if (resp.status == 200) {
                state.authToken = resp.data.access_token
                state.refreshToken = resp.data.refresh_token
                state.lastTokenRefresh = now()
                log.debug "Successfully refreshed Netatmo access token."
                return true
            }
        }
    } catch (groovyx.net.http.HttpResponseException e) {
        def errBody = e.response?.data ?: "No response body"
        log.error "HTTP error refreshing token (${e.statusCode}): ${errBody}"
    } catch (e) {
        log.error "Error refreshing token: ${e}"
    }
    return false
}

def installed() {
    initialize()
}

def updated() {
    unschedule()
    initialize()
}

def initialize() {
    if (state.authToken && homeId?.trim()) {
        fetchHomeMetadata()
        def interval = pollInterval ?: "15"
        "runEvery${interval}Minutes"(pollHomeStatus)
        pollHomeStatus()
    }
}

def fetchHomeMetadata(Boolean isRetry = false) {
    if (!state.authToken || !homeId?.trim()) return

    def params = [
        uri: "https://api.netatmo.com/api/homesdata",
        query: [home_id: homeId.trim()],
        headers: ["Authorization": "Bearer ${state.authToken}"]
    ]

    try {
        httpGet(params) { resp ->
            if (resp.status == 200) {
                def homes = resp.data?.body?.homes
                def targetHome = homes?.find { it.id == homeId.trim() }
                def roomMap = [:]
                def roomModulesMap = [:]
                def scheduleMap = [:]
                
                targetHome?.rooms?.each { room ->
                    roomMap[room.id] = room.name
                    if (room.module_ids) {
                        roomModulesMap[room.id] = room.module_ids
                    }
                }

                targetHome?.schedules?.each { sch ->
                    scheduleMap[sch.id] = sch.name
                    if (sch.selected == true) {
                        state.activeScheduleId = sch.id
                    }
                }

                state.roomNames = roomMap
                state.roomModules = roomModulesMap
                state.schedules = scheduleMap
                if (targetHome?.therm_mode) {
                    state.thermMode = targetHome.therm_mode
                }
                log.info "Fetched Netatmo metadata - Rooms: ${roomMap}, Schedules: ${scheduleMap}"
            }
        }
    } catch (groovyx.net.http.HttpResponseException e) {
        def errBody = e.response?.data ?: "No response body"
        if ((e.statusCode == 403 || e.statusCode == 401) && !isRetry) {
            log.info "Token expired while fetching home metadata (HTTP ${e.statusCode}), refreshing..."
            if (refreshAccessToken()) {
                fetchHomeMetadata(true)
            }
        } else {
            log.warn "Failed to fetch home metadata (homesdata - HTTP ${e.statusCode}): ${errBody}"
        }
    } catch (e) {
        log.warn "Failed to fetch home metadata (homesdata): ${e}"
    }
}

def pollHomeStatus(Boolean isRetry = false) {
    if (!state.authToken) {
        log.warn "Missing authorization token. Please log in via app settings."
        return
    }

    if (!homeId?.trim()) {
        log.error "Home ID is empty! Please enter your Home ID in app settings."
        return
    }

    if (!state.roomModules || !state.schedules) {
        fetchHomeMetadata()
    }

    def params = [
        uri: "https://api.netatmo.com/api/homestatus",
        query: [home_id: homeId.trim()],
        headers: ["Authorization": "Bearer ${state.authToken}"]
    ]

    try {
        httpGet(params) { resp ->
            if (resp.status == 200) {
                parseHomeStatus(resp.data)
            }
        }
    } catch (groovyx.net.http.HttpResponseException e) {
        def errBody = e.response?.data ?: "No response body"
        if ((e.statusCode == 403 || e.statusCode == 401) && !isRetry) {
            log.info "Token expired (HTTP ${e.statusCode}), refreshing..."
            if (refreshAccessToken()) {
                pollHomeStatus(true)
            }
        } else {
            log.error "HTTP error while fetching homestatus (${e.statusCode}): ${errBody}"
        }
    } catch (e) {
        log.error "Error connecting to Netatmo API: ${e}"
    }
}

def switchHomeSchedule(String scheduleIdOrName, Boolean isRetry = false) {
    if (!state.authToken) {
        log.warn "Missing authorization token."
        return false
    }

    if (!homeId?.trim()) {
        log.error "Home ID is empty! Please enter your Home ID in app settings."
        return false
    }

    if (!state.schedules) {
        fetchHomeMetadata()
    }

    // Resolve schedule ID if user passed schedule name
    String targetScheduleId = null
    if (state.schedules?.containsKey(scheduleIdOrName)) {
        targetScheduleId = scheduleIdOrName
    } else {
        def foundEntry = state.schedules?.find { k, v -> v?.equalsIgnoreCase(scheduleIdOrName?.trim()) }
        if (foundEntry) {
            targetScheduleId = foundEntry.key
        }
    }

    if (!targetScheduleId) {
        log.error "Schedule '${scheduleIdOrName}' not found. Available schedules: ${state.schedules}"
        return false
    }

    def params = [
        uri: "https://api.netatmo.com/api/switchhomeschedule",
        headers: ["Authorization": "Bearer ${state.authToken}"],
        body: [
            home_id: homeId.trim(),
            schedule_id: targetScheduleId
        ]
    ]

    try {
        httpPost(params) { resp ->
            if (resp.status == 200) {
                state.activeScheduleId = targetScheduleId
                def schName = state.schedules[targetScheduleId] ?: targetScheduleId
                log.info "Switched active home schedule to: ${schName} (${targetScheduleId})"
                runIn(3, "pollHomeStatus")
                return true
            }
        }
    } catch (groovyx.net.http.HttpResponseException e) {
        def errBody = e.response?.data ?: "No response body"
        if ((e.statusCode == 403 || e.statusCode == 401) && !isRetry) {
            log.info "Token expired while switching schedule, refreshing..."
            if (refreshAccessToken()) {
                return switchHomeSchedule(scheduleIdOrName, true)
            }
        } else {
            log.error "HTTP error while switching schedule (${e.statusCode}): ${errBody}"
        }
    } catch (e) {
        log.error "Error switching home schedule: ${e}"
    }
    return false
}

def setGlobalThermMode(String mode, Boolean isRetry = false) {
    if (!state.authToken) {
        log.warn "Missing authorization token."
        return false
    }

    if (!homeId?.trim()) {
        log.error "Home ID is empty! Please enter your Home ID in app settings."
        return false
    }

    if (!(mode in ["schedule", "away", "hg"])) {
        log.error "Invalid global heating mode requested: ${mode}"
        return false
    }

    def params = [
        uri: "https://api.netatmo.com/api/setthermmode",
        headers: ["Authorization": "Bearer ${state.authToken}"],
        body: [
            home_id: homeId.trim(),
            mode: mode
        ]
    ]

    try {
        httpPost(params) { resp ->
            if (resp.status == 200) {
                state.thermMode = mode
                log.info "Global home heating mode set to: ${mode}"
                runIn(3, "pollHomeStatus")
                return true
            }
        }
    } catch (groovyx.net.http.HttpResponseException e) {
        def errBody = e.response?.data ?: "No response body"
        if ((e.statusCode == 403 || e.statusCode == 401) && !isRetry) {
            log.info "Token expired while setting global mode, refreshing..."
            if (refreshAccessToken()) {
                return setGlobalThermMode(mode, true)
            }
        } else {
            log.error "HTTP error while setting global mode (${e.statusCode}): ${errBody}"
        }
    } catch (e) {
        log.error "Error setting global heating mode: ${e}"
    }
    return false
}

def setRoomThermpoint(String roomId, BigDecimal temp, Boolean isRetry = false) {
    if (!state.authToken) {
        log.warn "Missing authorization token."
        return false
    }

    if (!homeId?.trim()) {
        log.error "Home ID is empty! Please enter your Home ID in app settings."
        return false
    }

    def bodyParams = [
        home_id: homeId.trim(),
        room_id: roomId,
        mode: "manual",
        temp: temp
    ]

    def hours = overrideHours != null ? overrideHours.toInteger() : 3
    if (hours > 0) {
        long endtime = (now() / 1000L).toLong() + (hours * 3600L)
        bodyParams.endtime = endtime
    }

    def params = [
        uri: "https://api.netatmo.com/api/setroomthermpoint",
        headers: ["Authorization": "Bearer ${state.authToken}"],
        body: bodyParams
    ]

    try {
        httpPost(params) { resp ->
            if (resp.status == 200) {
                log.info "Set temperature to ${temp}°C for room ${roomId}"
                return true
            }
        }
    } catch (groovyx.net.http.HttpResponseException e) {
        def errBody = e.response?.data ?: "No response body"
        if ((e.statusCode == 403 || e.statusCode == 401) && !isRetry) {
            log.info "Token expired while setting temperature, refreshing..."
            if (refreshAccessToken()) {
                return setRoomThermpoint(roomId, temp, true)
            }
        } else {
            log.error "HTTP error while setting temperature (${e.statusCode}): ${errBody}"
        }
    } catch (e) {
        log.error "Error sending temperature setpoint to Netatmo: ${e}"
    }
    return false
}

def resumeRoomSchedule(String roomId, Boolean isRetry = false) {
    if (!state.authToken) return false

    if (!homeId?.trim()) {
        log.error "Home ID is empty! Please enter your Home ID in app settings."
        return false
    }

    def params = [
        uri: "https://api.netatmo.com/api/setroomthermpoint",
        headers: ["Authorization": "Bearer ${state.authToken}"],
        body: [
            home_id: homeId.trim(),
            room_id: roomId,
            mode: "home"
        ]
    ]

    try {
        httpPost(params) { resp ->
            if (resp.status == 200) {
                log.info "Resumed schedule for room ${roomId}"
                return true
            }
        }
    } catch (groovyx.net.http.HttpResponseException e) {
        def errBody = e.response?.data ?: "No response body"
        if ((e.statusCode == 403 || e.statusCode == 401) && !isRetry) {
            if (refreshAccessToken()) {
                return resumeRoomSchedule(roomId, true)
            }
        } else {
            log.error "HTTP error while resuming schedule (${e.statusCode}): ${errBody}"
        }
    } catch (e) {
        log.error "Error resuming schedule: ${e}"
    }
    return false
}

def parseHomeStatus(data) {
    def home = data?.body?.home
    def rooms = home?.rooms
    def modules = home?.modules
    if (!rooms) {
        log.debug "No room data found in homestatus response."
        return
    }

    if (home?.therm_mode) {
        state.thermMode = home.therm_mode
    }

    // Index modules by ID and extract relay/boiler status explicitly by module type
    def moduleById = [:]
    def systemInfo = [:]
    
    modules?.each { mod ->
        moduleById[mod.id] = mod
        if (mod.type == "NAPlug") {
            if (mod.wifi_strength != null) {
                systemInfo.wifiDbm = mod.wifi_strength as Integer
            }
            if (mod.reachable != null) {
                systemInfo.relayReachable = mod.reachable.toString()
            }
        }
        if (mod.type in ["NATherm1", "OTM"] && mod.boiler_status != null) {
            systemInfo.boilerStatus = mod.boiler_status ? "on" : "off"
        } else if (mod.boiler_status != null && systemInfo.boilerStatus == null) {
            systemInfo.boilerStatus = mod.boiler_status ? "on" : "off"
        }
    }

    if (state.activeScheduleId && state.schedules) {
        systemInfo.activeSchedule = state.schedules[state.activeScheduleId] ?: state.activeScheduleId
    }

    Set activeDnis = [] as Set

    rooms.each { room ->
        def dni = "netatmo-room-${room.id}"
        activeDnis.add(dni)
        def friendlyName = state.roomNames?."${room.id}" ?: "Room ${room.id}"
        def deviceLabel = "Netatmo ${friendlyName}"
        
        def child = getChildDevice(dni)
        if (!child) {
            log.info "Creating new device: ${deviceLabel} (${dni})"
            child = addChildDevice("custom", "Netatmo Virtual Thermostat", dni, [
                name: "Netatmo Virtual Thermostat",
                label: deviceLabel,
                isComponent: false
            ])
        } else if (child.label != deviceLabel && state.roomNames?."${room.id}") {
            child.setLabel(deviceLabel)
        }
        
        // Find all modules assigned to this room
        def assignedModuleIds = state.roomModules?."${room.id}" ?: []
        def assignedModules = assignedModuleIds.collect { moduleById[it] }.findAll { it != null }
        
        child.updateData(room, assignedModules, state.thermMode, systemInfo)
    }

    // Optionally prune child devices for rooms that no longer exist in Netatmo
    if (pruneDeletedRooms) {
        getChildDevices().each { child ->
            if (child.deviceNetworkId?.startsWith("netatmo-room-") && !(child.deviceNetworkId in activeDnis)) {
                log.info "Removing deleted Netatmo room device: ${child.label} (${child.deviceNetworkId})"
                deleteChildDevice(child.deviceNetworkId)
            }
        }
    }
}
