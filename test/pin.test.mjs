// Checks the band's PIN lock logic: hashing against Node's SHA-256, matching, and the wrong-try lockout.
import crypto from 'node:crypto'
import { sha256Hex } from '../src/common/scripts/totp.js'
import {
  isValidPin, hashPin, createPinState, parsePinState, matchesPin, lockSeconds, afterFailure, afterSuccess, makeSalt
} from '../src/common/scripts/pinLogic.js'

let failed = 0
function check(name, got, want) {
  if (got !== want) {
    failed++
    console.log(`FAIL ${name}: got ${got}, want ${want}`)
  }
}
const nodeHash = text => crypto.createHash('sha256').update(Buffer.from(text, 'latin1')).digest('hex')

for (const text of ['', 'abc', 'bandotp:0123456789abcdef:1234', 'x'.repeat(55), 'x'.repeat(56), 'x'.repeat(200)]) {
  check(`sha256Hex length ${text.length}`, sha256Hex(text), nodeHash(text))
}

check('valid pin', isValidPin('0420'), true)
check('too short', isValidPin('123'), false)
check('too long', isValidPin('12345'), false)
check('not digits', isValidPin('12a4'), false)
check('not a string', isValidPin(1234), false)

const salt = makeSalt()
check('salt is 16 hex chars', /^[0-9a-f]{16}$/.test(salt), true)
check('hash matches node', hashPin('1234', salt), nodeHash(`bandotp:${salt}:1234`))

let state = createPinState('1234', salt)
check('right pin', matchesPin(state, '1234'), true)
check('wrong pin', matchesPin(state, '1235'), false)
check('no state', matchesPin(null, '1234'), false)
check('same pin, other salt differs', hashPin('1234', 'aaaaaaaaaaaaaaaa') === state.hash, false)

// The record survives being stored as JSON; rubbish is treated as "no PIN".
const stored = parsePinState(JSON.stringify(state))
check('round trip', matchesPin(stored, '1234'), true)
check('rubbish', parsePinState('not json'), null)
check('empty object', parsePinState('{}'), null)
check('bad counters are reset', parsePinState(JSON.stringify({ ...state, fails: 'x', lockUntil: -5 })).fails, 0)

// Four wrong tries: no wait. The fifth: 30 s. The tenth: 60 s.
const t0 = 1_000_000
for (let i = 1; i <= 4; i++) state = afterFailure(state, t0)
check('no wait after 4', lockSeconds(state, t0), 0)
state = afterFailure(state, t0)
check('30 s after 5', lockSeconds(state, t0), 30)
check('counts down', lockSeconds(state, t0 + 12_500), 18)
check('over after 30 s', lockSeconds(state, t0 + 30_000), 0)
for (let i = 6; i <= 9; i++) state = afterFailure(state, t0 + 40_000)
check('no new wait after 9', lockSeconds(state, t0 + 40_000), 0)
state = afterFailure(state, t0 + 40_000)
check('60 s after 10', lockSeconds(state, t0 + 40_000), 60)
// A clock moved far back cannot make the wait longer than the lockout itself.
check('clock set back', lockSeconds(state, t0 - 10_000_000), 60)
state = afterSuccess(state)
check('success clears fails', state.fails, 0)
check('success clears wait', lockSeconds(state, t0 + 40_000), 0)
check('success keeps the pin', matchesPin(state, '1234'), true)

console.log(failed ? `${failed} check(s) failed` : 'all checks passed')
process.exit(failed ? 1 : 0)
