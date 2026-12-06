package hc.intellij

// The "real example programs do not crash X" sweeps run an editor feature from many places in every example file, and a search from one place reads every file of the folder, so the
// full sweep grows with the square of the folder. Day to day they run a sample (every third file, a few places in each); set HC_FULL_SWEEP=1 for the full sweep.
internal object SweepBudget {
    val full: Boolean = System.getenv("HC_FULL_SWEEP") != null

    /** Whether the file at [index] is searched from. */
    fun takesFile(index: Int): Boolean = full || index % 3 == 0

    /** How many distinct places in one file are searched from. */
    val placesPerFile: Int = if (full) Int.MAX_VALUE else 6
}
