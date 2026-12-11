// Checks the band's TOTP code against the RFC 6238 test vectors and against Node's own HMAC.
import crypto from 'node:crypto'
import { generateTotp, buildTokenState } from '../src/common/scripts/totp.js'

let failed = 0
function check(name, got, want) {
  if (got !== want) {
    failed++
    console.log(`FAIL ${name}: got ${got}, want ${want}`)
  }
}

const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'
function base32(buf) {
  let bits = ''
  for (const b of buf) bits += b.toString(2).padStart(8, '0')
  let out = ''
  for (let i = 0; i < bits.length; i += 5) out += ALPHABET[parseInt(bits.slice(i, i + 5).padEnd(5, '0'), 2)]
  return out
}

// RFC 6238 appendix B (8 digits, 30-second step).
const key1 = base32(Buffer.from('12345678901234567890'))
const key256 = base32(Buffer.from('12345678901234567890123456789012'))
const vectors = [
  [59, '94287082', '46119246'],
  [1111111109, '07081804', '68084774'],
  [1111111111, '14050471', '67062674'],
  [1234567890, '89005924', '91819424'],
  [2000000000, '69279037', '90698825'],
  [20000000000, '65353130', '77737706']
]
for (const [time, sha1, sha256] of vectors) {
  check(`rfc sha1 t=${time}`, generateTotp(key1, time * 1000, 30, 8, 'SHA1'), sha1)
  check(`rfc sha1 default t=${time}`, generateTotp(key1, time * 1000, 30, 8), sha1)
  check(`rfc sha256 t=${time}`, generateTotp(key256, time * 1000, 30, 8, 'SHA256'), sha256)
}

function reference(key, algo, counter, digits) {
  const msg = Buffer.alloc(8)
  msg.writeBigUInt64BE(BigInt(counter))
  const mac = crypto.createHmac(algo.toLowerCase(), key).update(msg).digest()
  const o = mac[mac.length - 1] & 0x0f
  const bin = ((mac[o] & 0x7f) << 24) | (mac[o + 1] << 16) | (mac[o + 2] << 8) | mac[o + 3]
  return String(bin % 10 ** digits).padStart(digits, '0')
}

// Random keys of many lengths, including ones longer than the 64-byte HMAC block.
for (let i = 0; i < 400; i++) {
  const key = crypto.randomBytes(1 + (i % 90))
  const time = Math.floor(Math.random() * 2 ** 36)
  const period = [15, 30, 60, 120][i % 4]
  const digits = i % 2 ? 6 : 8
  for (const algo of ['SHA1', 'SHA256']) {
    const want = reference(key, algo, Math.floor(time / period), digits)
    check(`random ${algo} #${i}`, generateTotp(base32(key), time * 1000, period, digits, algo), want)
  }
}

const state = buildTokenState(
  { id: 'x', issuer: 'I', accountName: 'A', secret: key256, digits: 8, period: 30, algorithm: 'SHA256' },
  59000
)
check('token state uses the algorithm', state.code, '46119246')
check('token state groups the code', state.groupedCode, '461 19246')
check('token state remaining', state.remaining, 1)

console.log(failed ? `${failed} check(s) failed` : 'all checks passed')
process.exit(failed ? 1 : 0)
