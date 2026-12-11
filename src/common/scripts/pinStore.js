import storage from "@system.storage"
import { parsePinState } from "./pinLogic"

const PIN_STORAGE_KEY = "bandotp_pin"

/** Calls back with the stored PIN record, or null when no PIN is set. */
export function loadPinState(callback) {
  storage.get({
    key: PIN_STORAGE_KEY,
    default: "",
    success: data => {
      callback(data ? parsePinState(data) : null)
    },
    fail: () => {
      callback(null)
    }
  })
}

export function savePinState(state, callback) {
  storage.set({
    key: PIN_STORAGE_KEY,
    value: JSON.stringify(state),
    success: () => {
      if (callback) {
        callback(true)
      }
    },
    fail: () => {
      if (callback) {
        callback(false)
      }
    }
  })
}

export function clearPinState(callback) {
  storage.set({
    key: PIN_STORAGE_KEY,
    value: "",
    success: () => {
      if (callback) {
        callback(true)
      }
    },
    fail: () => {
      if (callback) {
        callback(false)
      }
    }
  })
}
