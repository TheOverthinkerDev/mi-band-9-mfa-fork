import vibrator from "@system.vibrator"

/** A short buzz that confirms a tap was registered. Never lets a vibrator fault break the tap itself. */
export function tapFeedback() {
  try {
    vibrator.vibrate({ mode: "short" })
  } catch (error) {
    // No vibrator, or the call is not supported: the tap still does its job.
  }
}
