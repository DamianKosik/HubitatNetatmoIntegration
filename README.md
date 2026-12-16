# Netatmo HomeStatus Integration for Hubitat Elevation

- **Namespace:** `custom`
- **Author:** Damian Kosik
- **Version:** 1.2.2

## Overview

Custom Parent-Child integration connecting the **Netatmo Energy API** (`homestatus`, `homesdata`, `setroomthermpoint`, `setthermmode`, `switchhomeschedule`, and **Webhooks**) with **Hubitat Elevation**. It automatically discovers rooms and assigned radiator valves/thermostats, synchronizes temperatures, battery levels, window-open states, Auto-Adapt anticipation, manual setpoint expiration times, RF/Wi-Fi signal quality, and boiler relay status in real time via Webhooks, and provides full setpoint, schedule, and global heating mode control directly from Hubitat dashboards and Rule Machine.

---

## Netatmo Connect API Reference

This integration communicates with the official [Netatmo Connect API](https://dev.netatmo.com/apidocumentation). Below is the complete mapping of endpoints used:

| Feature | HTTP Method & Endpoint | Official Documentation |
| :--- | :--- | :--- |
| **OAuth2 Authorization** | `GET https://api.netatmo.com/oauth2/authorize` | [Netatmo OAuth2 Authorization Code Flow](https://dev.netatmo.com/apidocumentation/oauth#authorization-code) |
| **Token Exchange & Refresh** | `POST https://api.netatmo.com/oauth2/token` | [Netatmo OAuth2 Refreshing a Token](https://dev.netatmo.com/apidocumentation/oauth#refreshing-a-token) |
| **Home Topology, Rooms & Schedules** | `GET https://api.netatmo.com/api/homesdata` | [Netatmo Energy API - Homesdata](https://dev.netatmo.com/apidocumentation/energy#homesdata) |
| **Live Room & Module Telemetry** | `GET https://api.netatmo.com/api/homestatus` | [Netatmo Energy API - Homestatus](https://dev.netatmo.com/apidocumentation/energy#homestatus) |
| **Room Temperature Override** | `POST https://api.netatmo.com/api/setroomthermpoint` | [Netatmo Energy API - Setroomthermpoint](https://dev.netatmo.com/apidocumentation/energy#setroomthermpoint) |
| **Global Home Heating Mode** | `POST https://api.netatmo.com/api/setthermmode` | [Netatmo Energy API - Setthermmode](https://dev.netatmo.com/apidocumentation/energy#setthermmode) |
| **Active Heating Schedule Switch** | `POST https://api.netatmo.com/api/switchhomeschedule` | [Netatmo Energy API - Switchhomeschedule](https://dev.netatmo.com/apidocumentation/energy#switchhomeschedule) |
| **Instant Push Events** | `POST /webhook` (Hubitat Cloud Endpoint) | [Netatmo Webhooks Documentation](https://dev.netatmo.com/apidocumentation/general#webhooks) |

---

## Architecture & Files

| File | Hubitat Component | Namespace | Description |
| :--- | :--- | :--- | :--- |
| `netatmo-homestatus-app.groovy` | Parent App (**Apps Code**) | `custom` | Handles OAuth2 authorization, synchronized token refresh, Webhook push receiver, room/module/schedule mapping, optional stale room pruning, periodic fallback polling, and API write requests. |
| `netatmo-virtual-thermostat-driver.groovy` | Child Driver (**Drivers Code**) | `custom` | Represents each Netatmo room as a thermostat device with temperature, setpoint, expiration time, Auto-Adapt state, battery, open-window contact, RF/Wi-Fi signal, boiler status, and schedule/mode commands. |
| `packageManifest.json` | Hubitat Package Manager | `custom` | HPM package manifest referencing the repository source files. |
| `repository.json` | Hubitat Package Manager | `custom` | HPM custom repository descriptor for `DamianKosik/HubitatNetatmoIntegration`. |

---

## Installation & Configuration

### Method A: Hubitat Package Manager (HPM)
1. Open **Hubitat Package Manager** -> **Install** -> **From a URL** (or add `https://raw.githubusercontent.com/DamianKosik/HubitatNetatmoIntegration/main/repository.json` as a custom repository).
2. Install **Netatmo HomeStatus Integration**.

### Method B: Manual Installation
1. **Install Driver first:**
   - Go to **Developer Tools** -> **Drivers Code** -> **New Driver**.
   - Paste the contents of `netatmo-virtual-thermostat-driver.groovy` and click **Save**.
2. **Install App:**
   - Go to **Developer Tools** -> **Apps Code** -> **New App**.
   - Paste the contents of `netatmo-homestatus-app.groovy` and click **Save**.
   - Click the **OAuth** button in the top-right corner, select **Enable OAuth in App**, and click **Update**.

### Netatmo Developer Portal & Webhook Setup
1. Log in to [Netatmo Developer Portal](https://dev.netatmo.com/) and create a new application.
2. Copy the **Client ID** and **Client Secret**, and set **Redirect URI** to:
   ```text
   https://cloud.hubitat.com/oauth/stateredirect
   ```
3. In Hubitat, go to **Apps** -> **Add User App** -> select **Netatmo HomeStatus Integration**.
4. Enter your **Client ID**, **Client Secret**, **Home ID**, preferred **Fallback Polling Interval**, and **Manual Setpoint Duration**, then click **Done** and reopen the app.
5. Click **Connect to Netatmo Account**, log in, and grant permissions (`read_thermostat`, `write_thermostat`, `read_station`).
6. Copy the generated **Webhook URL** displayed in the **Netatmo Webhook URL (Instant Push Updates)** section of the Hubitat app, paste it into the **Webhook URI** field in your app settings at [dev.netatmo.com](https://dev.netatmo.com/), and click **Save**.
7. Return to the Hubitat app page and click **Done**. All rooms will be created automatically under **Devices**.

---

## Device Capabilities, Attributes & Commands

### Capabilities
- `TemperatureMeasurement`
- `ThermostatHeatingSetpoint`
- `ThermostatOperatingState`
- `ContactSensor` (mapped to Netatmo `open_window` detection)
- `Battery`
- `Refresh`

### Attributes
| Attribute | Type / Unit | Source / Description |
| :--- | :--- | :--- |
| `temperature` | Number (`°C`) | Current measured room temperature (`therm_measured_temperature`). |
| `heatingSetpoint` | Number (`°C`) | Target room temperature (`therm_setpoint_temperature`). |
| `thermostatSetpoint` | Number (`°C`) | Mirror of `heatingSetpoint` for full compatibility with Hubitat Dashboard Thermostat tiles and voice assistants. |
| `thermostatOperatingState` | Enum | `heating` when `heating_power_request > 0`, otherwise `idle`. |
| `heatingPowerRequest` | Number (`%`) | Valve opening / heat demand percentage (`0`–`100%`). |
| `contact` | Enum | `open` if open window is detected (`open_window: true`), otherwise `closed`. |
| `setpointMode` | String | Room setpoint mode (`schedule`, `manual`, `hg`, `away`). |
| `setpointEndTime` | String | Formatted expiration date/time (`yyyy-MM-dd HH:mm`) for manual/temporary overrides, or `"none"`. |
| `setpointEndTimestamp` | Number | Raw Unix timestamp (seconds) when manual setpoint expires (`therm_setpoint_end_time`), or `0`. |
| `anticipating` | String | `"true"` when Netatmo Auto-Adapt pre-heating is active; `"false"` otherwise. |
| `homeMode` | String | Global home heating mode (`schedule`, `away`, `hg`). |
| `activeSchedule` | String | Name of the currently active heating schedule. |
| `boilerStatus` | String | Boiler relay state (`on` / `off`) from `NATherm1` / `OTM` (`boiler_status`). |
| `battery` | Number (`%`) | Lowest battery percentage among modules assigned to the room (calculated from mV). |
| `batteryState` | String | Netatmo textual battery status (`full`, `high`, `medium`, `low`, `very_low`). |
| `reachable` | String | `"true"` if all modules in the room are online; `"false"` if any module is unreachable. |
| `relayReachable` | String | `"true"` if the main Netatmo Relay (`NAPlug`) is online; `"false"` otherwise. |
| `rfStrength` | Number (`%`) | Lowest radio signal quality (`0`–`100%`) among modules in the room. |
| `rfDbm` | Number (`dBm`) | Raw RF radio signal value (`rf_strength`) of the weakest module in the room. |
| `relayWifiStrength` | Number (`%`) | Wi-Fi signal quality (`0`–`100%`) of the Netatmo Relay (`NAPlug`). |
| `relayWifiDbm` | Number (`dBm`) | Raw Wi-Fi signal value (`wifi_strength`) of the Netatmo Relay. |

### Commands
- `setHeatingSetpoint(temperature)` – Sets manual target temperature (`5.0`–`30.0°C` in `0.5°C` increments) for the configured duration via [`/api/setroomthermpoint`](https://dev.netatmo.com/apidocumentation/energy#setroomthermpoint).
- `resumeSchedule()` – Cancels manual override and returns the room to its normal schedule (`mode: "home"`) via [`/api/setroomthermpoint`](https://dev.netatmo.com/apidocumentation/energy#setroomthermpoint).
- `setModeSchedule()` – Switches the entire home to normal weekly schedule (`schedule`) via [`/api/setthermmode`](https://dev.netatmo.com/apidocumentation/energy#setthermmode).
- `setModeAway()` – Switches the entire home to Away mode (`away`) via [`/api/setthermmode`](https://dev.netatmo.com/apidocumentation/energy#setthermmode).
- `setModeFrostGuard()` – Switches the entire home to Frost Guard mode (`hg`) via [`/api/setthermmode`](https://dev.netatmo.com/apidocumentation/energy#setthermmode).
- `setSchedule(scheduleNameOrId)` – Switches the active home heating schedule by exact name (e.g. `Weekend`) or schedule ID via [`/api/switchhomeschedule`](https://dev.netatmo.com/apidocumentation/energy#switchhomeschedule).
- `refresh()` – Triggers an immediate poll of [`/api/homestatus`](https://dev.netatmo.com/apidocumentation/energy#homestatus).
