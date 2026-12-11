const BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

// RFC-compatible Base32 test secret used only as an out-of-the-box display example.
export const MFA_ACCOUNTS = [
]

export function getAccountById(id) {
  for (let index = 0; index < MFA_ACCOUNTS.length; index++) {
    if (MFA_ACCOUNTS[index].id === id) {
      return MFA_ACCOUNTS[index]
    }
  }
  return null
}

export function buildTokenState(account, now) {
  const timestamp = now || Date.now()
  const period = account.period || 30
  const digits = account.digits || 6
  const code = generateTotp(account.secret, timestamp, period, digits, account.algorithm)
  const periodMilliseconds = period * 1000
  const elapsedMilliseconds = timestamp % periodMilliseconds
  const remainingMilliseconds = periodMilliseconds - elapsedMilliseconds
  const remaining = Math.ceil(remainingMilliseconds / 1000)
  const progress = Math.round((remainingMilliseconds * 100) / periodMilliseconds)

  return {
    id: account.id,
    issuer: account.issuer,
    accountName: account.accountName,
    code,
    groupedCode: groupCode(code),
    remaining,
    period,
    digits,
    progress,
    status: remaining <= 5 ? "Expiring" : "Valid"
  }
}

// algorithm: "SHA1" (default) or "SHA256".
export function generateTotp(secret, timestamp, period, digits, algorithm) {
  const counter = Math.floor(Math.floor(timestamp / 1000) / period)
  const keyBytes = decodeBase32(secret)
  const counterBytesValue = counterBytes(counter)
  const digest = hmac(algorithm === "SHA256" ? sha256 : sha1, keyBytes, counterBytesValue)
  const offset = digest[digest.length - 1] & 0x0f
  const binary =
    ((digest[offset] & 0x7f) << 24) |
    ((digest[offset + 1] & 0xff) << 16) |
    ((digest[offset + 2] & 0xff) << 8) |
    (digest[offset + 3] & 0xff)
  const otp = binary % Math.pow(10, digits)
  return padLeft(String(otp), digits)
}

// SHA-256 of a text (characters taken as bytes), as lowercase hex. Used for the PIN lock.
export function sha256Hex(text) {
  const bytes = []
  for (let index = 0; index < text.length; index++) {
    bytes.push(text.charCodeAt(index) & 0xff)
  }
  const digest = sha256(bytes)
  let hex = ""
  for (let index = 0; index < digest.length; index++) {
    hex += padLeft(digest[index].toString(16), 2)
  }
  return hex
}

function groupCode(code) {
  if (code.length <= 4) {
    return code
  }
  return `${code.slice(0, 3)} ${code.slice(3)}`
}

function decodeBase32(value) {
  const cleanValue = value.toUpperCase().replace(/[\s=-]/g, "")
  const bytes = []
  let bits = 0
  let bitLength = 0

  for (let index = 0; index < cleanValue.length; index++) {
    const alphabetIndex = BASE32_ALPHABET.indexOf(cleanValue[index])
    if (alphabetIndex < 0) {
      continue
    }
    bits = (bits << 5) | alphabetIndex
    bitLength += 5
    if (bitLength >= 8) {
      bytes.push((bits >> (bitLength - 8)) & 0xff)
      bitLength -= 8
    }
  }

  return bytes
}

function counterBytes(counter) {
  const high = Math.floor(counter / 0x100000000)
  const low = counter >>> 0
  return [
    (high >>> 24) & 0xff,
    (high >>> 16) & 0xff,
    (high >>> 8) & 0xff,
    high & 0xff,
    (low >>> 24) & 0xff,
    (low >>> 16) & 0xff,
    (low >>> 8) & 0xff,
    low & 0xff
  ]
}

function hmac(hash, keyBytes, messageBytes) {
  let normalizedKey = keyBytes.slice()
  if (normalizedKey.length > 64) {
    normalizedKey = hash(normalizedKey)
  }

  while (normalizedKey.length < 64) {
    normalizedKey.push(0)
  }

  const outerPad = []
  const innerPad = []
  for (let index = 0; index < 64; index++) {
    outerPad[index] = normalizedKey[index] ^ 0x5c
    innerPad[index] = normalizedKey[index] ^ 0x36
  }

  return hash(outerPad.concat(hash(innerPad.concat(messageBytes))))
}

function sha1(messageBytes) {
  const bytes = messageBytes.slice()
  const originalBitLength = bytes.length * 8
  bytes.push(0x80)

  while (bytes.length % 64 !== 56) {
    bytes.push(0)
  }

  for (let shift = 56; shift >= 0; shift -= 8) {
    bytes.push(Math.floor(originalBitLength / Math.pow(2, shift)) & 0xff)
  }

  let h0 = 0x67452301
  let h1 = 0xefcdab89
  let h2 = 0x98badcfe
  let h3 = 0x10325476
  let h4 = 0xc3d2e1f0

  for (let chunk = 0; chunk < bytes.length; chunk += 64) {
    const words = new Array(80)
    for (let index = 0; index < 16; index++) {
      const offset = chunk + index * 4
      words[index] =
        (bytes[offset] << 24) |
        (bytes[offset + 1] << 16) |
        (bytes[offset + 2] << 8) |
        bytes[offset + 3]
    }

    for (let index = 16; index < 80; index++) {
      words[index] = rotateLeft(
        words[index - 3] ^ words[index - 8] ^ words[index - 14] ^ words[index - 16],
        1
      )
    }

    let a = h0
    let b = h1
    let c = h2
    let d = h3
    let e = h4

    for (let index = 0; index < 80; index++) {
      let f
      let k
      if (index < 20) {
        f = (b & c) | (~b & d)
        k = 0x5a827999
      } else if (index < 40) {
        f = b ^ c ^ d
        k = 0x6ed9eba1
      } else if (index < 60) {
        f = (b & c) | (b & d) | (c & d)
        k = 0x8f1bbcdc
      } else {
        f = b ^ c ^ d
        k = 0xca62c1d6
      }

      const temp = (rotateLeft(a, 5) + f + e + k + words[index]) | 0
      e = d
      d = c
      c = rotateLeft(b, 30)
      b = a
      a = temp
    }

    h0 = (h0 + a) | 0
    h1 = (h1 + b) | 0
    h2 = (h2 + c) | 0
    h3 = (h3 + d) | 0
    h4 = (h4 + e) | 0
  }

  return wordsToBytes([h0, h1, h2, h3, h4])
}

const K256 = [
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
]

function sha256(message) {
  const bytes = message.slice()
  const bitLength = message.length * 8
  bytes.push(0x80)
  while (bytes.length % 64 !== 56) {
    bytes.push(0)
  }
  for (let shift = 56; shift >= 0; shift -= 8) {
    bytes.push(Math.floor(bitLength / Math.pow(2, shift)) & 0xff)
  }
  const h = [
    0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19
  ]
  const w = new Array(64)

  for (let chunk = 0; chunk < bytes.length; chunk += 64) {
    for (let i = 0; i < 16; i++) w[i] = readWord(bytes, chunk + i * 4)
    for (let i = 16; i < 64; i++) {
      const s0 = rotateRight(w[i - 15], 7) ^ rotateRight(w[i - 15], 18) ^ (w[i - 15] >>> 3)
      const s1 = rotateRight(w[i - 2], 17) ^ rotateRight(w[i - 2], 19) ^ (w[i - 2] >>> 10)
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) | 0
    }

    let a = h[0]
    let b = h[1]
    let c = h[2]
    let d = h[3]
    let e = h[4]
    let f = h[5]
    let g = h[6]
    let hh = h[7]
    for (let i = 0; i < 64; i++) {
      const s1 = rotateRight(e, 6) ^ rotateRight(e, 11) ^ rotateRight(e, 25)
      const ch = (e & f) ^ (~e & g)
      const t1 = (hh + s1 + ch + K256[i] + w[i]) | 0
      const s0 = rotateRight(a, 2) ^ rotateRight(a, 13) ^ rotateRight(a, 22)
      const maj = (a & b) ^ (a & c) ^ (b & c)
      const t2 = (s0 + maj) | 0
      hh = g
      g = f
      f = e
      e = (d + t1) | 0
      d = c
      c = b
      b = a
      a = (t1 + t2) | 0
    }
    h[0] = (h[0] + a) | 0
    h[1] = (h[1] + b) | 0
    h[2] = (h[2] + c) | 0
    h[3] = (h[3] + d) | 0
    h[4] = (h[4] + e) | 0
    h[5] = (h[5] + f) | 0
    h[6] = (h[6] + g) | 0
    h[7] = (h[7] + hh) | 0
  }
  return wordsToBytes(h)
}

function rotateRight(value, bits) {
  return (value >>> bits) | (value << (32 - bits))
}

function readWord(bytes, offset) {
  return (bytes[offset] << 24) | (bytes[offset + 1] << 16) | (bytes[offset + 2] << 8) | bytes[offset + 3]
}

function rotateLeft(value, bits) {
  return (value << bits) | (value >>> (32 - bits))
}

function wordsToBytes(words) {
  const bytes = []
  words.forEach(word => {
    bytes.push((word >>> 24) & 0xff)
    bytes.push((word >>> 16) & 0xff)
    bytes.push((word >>> 8) & 0xff)
    bytes.push(word & 0xff)
  })
  return bytes
}

function padLeft(value, length) {
  let result = value
  while (result.length < length) {
    result = `0${result}`
  }
  return result
}
