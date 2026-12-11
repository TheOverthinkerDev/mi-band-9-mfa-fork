import { sha256Hex } from "./totp.js"

// The PIN lock only hides the codes from someone who picks up the band.
// It does not encrypt the stored accounts.

export const PIN_LENGTH = 4
const FAILS_PER_LOCKOUT = 5
const LOCKOUT_STEP_MS = 30000

export function isValidPin(pin) {
  return typeof pin === "string" && pin.length === PIN_LENGTH && /^[0-9]+$/.test(pin)
}

export function makeSalt() {
  let salt = ""
  for (let index = 0; index < 16; index++) {
    salt += Math.floor(Math.random() * 16).toString(16)
  }
  return salt
}

export function hashPin(pin, salt) {
  return sha256Hex(`bandotp:${salt}:${pin}`)
}

/** The record that is stored for a new PIN. */
export function createPinState(pin, salt) {
  return { salt, hash: hashPin(pin, salt), fails: 0, lockUntil: 0 }
}

/** Reads a stored record; null when there is no usable PIN. */
export function parsePinState(raw) {
  try {
    const state = typeof raw === "object" ? raw : JSON.parse(raw)
    if (!state || typeof state.salt !== "string" || typeof state.hash !== "string" || state.hash.length !== 64) {
      return null
    }
    return {
      salt: state.salt,
      hash: state.hash,
      fails: Number(state.fails) > 0 ? Math.floor(Number(state.fails)) : 0,
      lockUntil: Number(state.lockUntil) > 0 ? Number(state.lockUntil) : 0
    }
  } catch (error) {
    return null
  }
}

export function matchesPin(state, pin) {
  return !!state && isValidPin(pin) && hashPin(pin, state.salt) === state.hash
}

/** Whole seconds until another try is allowed; 0 when a try is allowed now. */
export function lockSeconds(state, now) {
  if (!state || !state.lockUntil || state.lockUntil <= now) {
    return 0
  }
  // A clock set far back must not lock the band for longer than the longest real lockout.
  const longest = LOCKOUT_STEP_MS * Math.max(1, Math.floor(state.fails / FAILS_PER_LOCKOUT))
  return Math.ceil(Math.min(state.lockUntil - now, longest) / 1000)
}

/** The record after a wrong PIN: every fifth wrong try starts a wait, 30 s longer each time. */
export function afterFailure(state, now) {
  const fails = state.fails + 1
  let lockUntil = state.lockUntil
  if (fails % FAILS_PER_LOCKOUT === 0) {
    lockUntil = now + LOCKOUT_STEP_MS * (fails / FAILS_PER_LOCKOUT)
  }
  return { salt: state.salt, hash: state.hash, fails, lockUntil }
}

export function afterSuccess(state) {
  return { salt: state.salt, hash: state.hash, fails: 0, lockUntil: 0 }
}
