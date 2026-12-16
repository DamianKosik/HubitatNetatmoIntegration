# Netatmo HomeStatus Integration for Hubitat Elevation

A custom Hubitat Elevation integration (Parent App + Child Virtual Thermostat Driver) for controlling and monitoring **Netatmo Energy** devices (Smart Thermostat & Smart Radiator Valves) using the official [Netatmo Connect Cloud API](https://dev.netatmo.com/apidocumentation).

* **Author:** Damian Kosik
* **Namespace:** `custom`
* **Version:** `1.2.1`
* **Repository:** [DamianKosik/HubitatNetatmoIntegration](https://github.com/DamianKosik/HubitatNetatmoIntegration)

---

## Features

* **OAuth2 Authorization & Automatic Token Refresh:** Full [Authorization Code Grant](https://dev.netatmo.com/apidocumentation/oauth#authorization-code) flow with automatic `401`/`403` error recovery via `refresh_token`.
* **Instant Push Updates (Webhooks):** Built-in cloud endpoint receiving real-time events from Netatmo servers within 1–2 seconds of any physical valve adjustment, mode change, or boiler event ([Netatmo Webhooks](https://dev.netatmo.com/apidocumentation/webhooks)).
* **Room Thermostat Control:**
  * Read measured temperature (`temperature`), target setpoint (`heatingSetpoint`), operating state (`heating` / `idle`), and valve heating demand (`heatingPowerRequest` 0–100%).
  * Set manual temperature overrides (`setHeatingSetpoint`) with configurable expiration duration (`0` = permanent, `1–24h`).
  * Track temporary override expiration (`setpointEndTime`, `setpointEndTimestamp`) and Auto-Adapt pre-heating status (`anticipating`).
  * Return individual rooms to the active schedule (`resumeSchedule`).
* **Global Home Modes & Schedule Switching:**
  * Switch home-wide heating modes (`schedule`, `away`, `hg` / Frost Guard) from the App UI or Rule Machine.
  * Switch active weekly heating schedules (`switchhomeschedule`) by schedule name or ID.
* **Hardware Diagnostics & Window Detection:**
  * Open window detection exposed as a standard Hubitat `ContactSensor` (`open` / `closed`).
  * Battery percentage (`battery`) and state (`batteryState`) calculated from module voltage (`battery_level` in mV).
  * Boiler relay state (`boilerStatus`), RF radio signal strength (`rfStrength` / `rfDbm`), relay Wi-Fi signal (`relayWifiStrength` / `relayWifiDbm`), and module reachability (`reachable` / `relayReachable`).

---

## Netatmo API Reference

This integration communicates with the following official Netatmo Connect API endpoints:

| Feature / Action | HTTP Method & Endpoint | Official Documentation |
| :--- | :--- | :--- |
| **OAuth2 Authorization** | `GET /oauth2/authorize` | [Netatmo OAuth2 Authorization Code Flow](https://dev.netatmo.com/apidocumentation/oauth#authorization-code) |
| **Token Exchange & Refresh** | `POST /oauth2/token` | [Netatmo OAuth2 Refreshing a Token](https://dev.netatmo.com/apidocumentation/oauth#refreshing-a-token) |
| **Home Topology, Rooms & Schedules** | `GET /api/homesdata` | [Netatmo Energy API – `homesdata`](https://dev.netatmo.com/apidocumentation/energy#homesdata) |
| **Real-Time Room & Module Status** | `GET /api/homestatus` | [Netatmo Energy API – `homestatus`](https://dev.netatmo.com/apidocumentation/energy#homestatus) |
| **Set Room Temperature / Resume Schedule** | `POST /api/setroomthermpoint` | [Netatmo Energy API – `setroomthermpoint`](https://dev.netatmo.com/apidocumentation/energy#setroomthermpoint) |
| **Set Global Home Heating Mode** | `POST /api/setthermmode` | [Netatmo Energy API – `setthermmode`](https://dev.netatmo.com/apidocumentation/energy#setthermmode) |
| **Switch Active Heating Schedule** | `POST /api/switchhomeschedule` | [Netatmo Energy API – `switchhomeschedule`](https://dev.netatmo.com/apidocumentation/energy#switchhomeschedule) |
| **Instant Push Notifications** | `POST <Hubitat Webhook URL>` | [Netatmo Connect – Webhooks Guide](https://dev.netatmo.com/apidocumentation/webhooks) |

### Required OAuth2 Scopes
* `read_thermostat` – Read room temperatures, schedules, valve status, and boiler relay metrics.
* `write_thermostat` – Modify room temperature setpoints, global heating modes, and active schedules.
* `read_station` – Optional scope included for compatibility with Netatmo Weather Station tokens.

---

## Prerequisites (Netatmo Developer Portal)

1. Go to the [Netatmo Developer Portal](https://dev.netatmo.com/) and log in with your Netatmo account.
2. Navigate to **My Apps** and create a new application (or open an existing one).
3. Copy your **Client ID** and **Client Secret**.
4. Set the **Redirect URI** to Hubitat's cloud OAuth redirect endpoint:
   ```text
   https://cloud.hubitat.com/oauth/stateredirect
   ```
5. Find your **Home ID** (visible in the URL of the [Netatmo Energy Web App](https://my.netatmo.com/) or in the response of `/api/homesdata`).

---

## Installation

### Option A: Hubitat Package Manager (HPM)
1. Open **Hubitat Package Manager** on your hub.
2. Select **Install** -> **From a URL** (or add `https://raw.githubusercontent.com/DamianKosik/HubitatNetatmoIntegration/main/repository.json` as a Custom Repository).
3. Paste the manifest URL:
   ```text
   https://raw.githubusercontent.com/DamianKosik/HubitatNetatmoIntegration/main/packageManifest.json
   ```
4. Complete the installation wizard.

### Option B: Manual Installation
1. **Install the Driver:**
   * In Hubitat, go to **Developer Tools** -> **Drivers Code** -> **+ New Driver**.
   * Paste the contents of `netatmo-virtual-thermostat-driver.groovy` and click **Save**.
2. **Install the App:**
   * Go to **Developer Tools** -> **Apps Code** -> **+ New App**.
   * Paste the contents of `netatmo-homestatus-app.groovy` and click **Save**.
   * Click the **OAuth** button in the top right corner of the editor, click **Enable OAuth in App**, and click **Update**.
3. **Configure the App:**
   * Go to **Apps** -> **+ Add User App** -> **Netatmo HomeStatus Integration**.
   * Enter your **Client ID**, **Client Secret**, and **Home ID**.
   * Click **Connect to Netatmo Account** and authorize access.
   * *(Recommended)* Copy the generated **Netatmo Webhook URL** from the app page and paste it into the **Webhook URI** field in your app settings at [dev.netatmo.com](https://dev.netatmo.com/).
   * Click **Done**. Child devices (`Netatmo <Room Name>`) will be created automatically.

---

## Child Driver Reference (`Netatmo Virtual Thermostat`)

### Attributes

| Attribute | Type | Unit | Description & API Source |
| :--- | :--- | :--- | :--- |
| `temperature` | Number | `°C` | Current measured room temperature (`therm_measured_temperature`). |
| `heatingSetpoint` | Number | `°C` | Current target temperature (`therm_setpoint_temperature`). |
| `thermostatOperatingState` | String | — | `heating` when `heating_power_request > 0`, otherwise `idle`. |
| `heatingPowerRequest` | Number | `%` | Valve opening / heating demand (`0–100%`, `heating_power_request`). |
| `setpointMode` | String | — | Room setpoint mode: `schedule`, `manual`, `away`, `hg`, `max`, or `off` (`therm_setpoint_mode`). |
| `setpointEndTime` | String | — | Local expiration time (`yyyy-MM-dd HH:mm`) of a temporary manual override, or `none`. |
| `setpointEndTimestamp` | Number | `s` | Raw Unix timestamp (`therm_setpoint_end_time`) when the manual setpoint expires (`0` if none). |
| `anticipating` | String | — | `true` if Netatmo Auto-Adapt pre-heating is active (`anticipating`), otherwise `false`. |
| `contact` | String | — | Open window detection (`open` / `closed` mapped from `open_window`). |
| `battery` | Number | `%` | Lowest battery percentage among valves/thermostats assigned to the room (`battery_level`). |
| `batteryState` | String | — | Netatmo textual battery state (`full`, `high`, `medium`, `low`, `very_low`). |
| `reachable` | String | — | `true` if all modules in the room are reachable (`reachable`), `false` otherwise. |
| `rfStrength` | Number | `%` | Lowest 868 MHz radio signal percentage among room modules (`rf_strength`). |
| `rfDbm` | Number | `dBm` | Raw RF signal attenuation in dBm (`rf_strength`). |
| `homeMode` | String | — | Global home heating mode (`schedule`, `away`, `hg`). |
| `activeSchedule` | String | — | Name of the currently active weekly schedule (`schedules[].name`). |
| `boilerStatus` | String | — | Boiler relay call-for-heat status (`on` / `off` from `boiler_status`). |
| `relayReachable` | String | — | Reachability status of the main Netatmo Relay (`NAPlug`). |
| `relayWifiStrength` | Number | `%` | Wi-Fi signal percentage of the main Netatmo Relay (`wifi_strength`). |
| `relayWifiDbm` | Number | `dBm` | Raw Wi-Fi signal attenuation of the relay in dBm. |

### Commands

| Command | Parameters | Description |
| :--- | :--- | :--- |
| `setHeatingSetpoint` | `temperature` (Number) | Sets a manual temperature override (`5.0°C – 30.0°C`, `0.5°C` steps) via [`/api/setroomthermpoint`](https://dev.netatmo.com/apidocumentation/energy#setroomthermpoint). |
| `resumeSchedule` | — | Cancels manual override in the room and returns to the active schedule (`mode: "home"`). |
| `setModeSchedule` | — | Sets global home mode to normal schedule via [`/api/setthermmode`](https://dev.netatmo.com/apidocumentation/energy#setthermmode). |
| `setModeAway` | — | Sets global home mode to `away`. |
| `setModeFrostGuard` | — | Sets global home mode to Frost Guard (`hg`). |
| `setSchedule` | `scheduleNameOrId` (String) | Activates a weekly schedule by exact name (e.g. `Winter`) or ID via [`/api/switchhomeschedule`](https://dev.netatmo.com/apidocumentation/energy#switchhomeschedule). |
| `refresh` | — | Triggers an immediate [`/api/homestatus`](https://dev.netatmo.com/apidocumentation/energy#homestatus) poll. |