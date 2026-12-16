# Netatmo HomeStatus Integration for Hubitat Elevation

- **Namespace:** `custom`
- **Author:** Damian Kosik
- **Version:** 1.1.0

## Overview

Custom Parent-Child integration connecting **Netatmo Energy API** (`homestatus`, `homesdata`, `setroomthermpoint`, `setthermmode`, and **Webhooks**) with **Hubitat Elevation**. It automatically discovers rooms and assigned radiator valves/thermostats, synchronizes temperatures, battery levels, window-open states in real time via Webhooks, and allows full setpoint and global heating mode control directly from Hubitat dashboards and Rule Machine.

---

## Architecture & Files

| File | Hubitat Component | Namespace | Description |
| :--- | :--- | :--- | :--- |
| `netatmo-homestatus-app.groovy` | Parent App (**Apps Code**) | `custom` | Handles OAuth2 authorization, automatic token refresh, Webhook push receiver, room/module mapping, periodic fallback polling, and API write requests. |
| `netatmo-virtual-thermostat-driver.groovy` | Child Driver (**Drivers Code**) | `custom` | Represents each Netatmo room as a thermostat device with temperature, setpoint, battery, open-window contact, and mode commands. |

---

## Installation & Configuration

### 1. Netatmo Developer Portal Setup
1. Log in to [dev.netatmo.com](https://dev.netatmo.com/) and create a new application.
2. Copy the **Client ID** and **Client Secret**.
3. Set **Redirect URI** to:
   ```text
   https://cloud.hubitat.com/oauth/stateredirect
   ```
4. Save the application settings.

### 2. Install Driver & App in Hubitat
1. **Install Driver first:**
   - Go to **Developer Tools** -> **Drivers Code** -> **New Driver**.
   - Paste the contents of `netatmo-virtual-thermostat-driver.groovy` and click **Save**.
2. **Install App:**
   - Go to **Developer Tools** -> **Apps Code** -> **New App**.
   - Paste the contents of `netatmo-homestatus-app.groovy` and click **Save**.
   - Click the **OAuth** button in the top-right corner, select **Enable OAuth in App**, and click **Update**.

### 3. Authorize & Configure Webhook
1. Go to **Apps** -> **Add User App** -> select **Netatmo HomeStatus Integration**.
2. Enter your **Client ID**, **Client Secret**, **Home ID**, preferred **Fallback Polling Interval**, and **Manual Setpoint Duration**.
3. Click **Done**, then reopen the app from the **Apps** list.
4. Click **Connect to Netatmo Account**, log in, and grant permissions (`read_thermostat`, `write_thermostat`, `read_station`).
5. Copy the generated **Webhook URL** displayed in the **Netatmo Webhook URL (Instant Push Updates)** section of the Hubitat app, paste it into the **Webhook URI** field in your app settings at [dev.netatmo.com](https://dev.netatmo.com/), and click **Save**.
6. Return to the Hubitat app page and click **Done**. All rooms will be created automatically under **Devices**.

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
| `thermostatOperatingState` | Enum | `heating` when `heating_power_request > 0`, otherwise `idle`. |
| `heatingPowerRequest` | Number (`%`) | Valve opening / heat demand percentage (`0`–`100%`). |
| `contact` | Enum | `open` if open window is detected (`open_window: true`), otherwise `closed`. |
| `setpointMode` | String | Room setpoint mode (`schedule`, `manual`, `hg`, `away`). |
| `homeMode` | String | Global home heating mode (`schedule`, `away`, `hg`). |
| `battery` | Number (`%`) | Lowest battery percentage among modules assigned to the room (calculated from mV). |
| `batteryState` | String | Netatmo textual battery status (`full`, `high`, `medium`, `low`, `very_low`). |
| `reachable` | String | `"true"` if all modules in the room are online; `"false"` if any module is unreachable. |

### Commands
- `setHeatingSetpoint(temperature)` – Sets manual target temperature (`5.0`–`30.0°C` in `0.5°C` increments) for the configured duration.
- `resumeSchedule()` – Cancels manual override and returns the room to its normal schedule (`mode: "home"`).
- `setModeSchedule()` – Switches the entire home to normal weekly schedule (`schedule`).
- `setModeAway()` – Switches the entire home to Away mode (`away`).
- `setModeFrostGuard()` – Switches the entire home to Frost Guard mode (`hg`).
- `refresh()` – Triggers an immediate poll of `/api/homestatus`.
