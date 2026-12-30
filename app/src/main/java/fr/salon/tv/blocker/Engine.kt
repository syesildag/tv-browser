package fr.salon.tv.blocker

/** The Rust side; see native/src/lib.rs. Safe to call from any thread. */
internal object Engine {
    init { System.loadLibrary("salon_blocker") }

    /** Prepares filter lists for [load]. Returns the number of lines, or -1. */
    @JvmStatic external fun compile(lists: Array<String>, out: String): Int
    @JvmStatic external fun load(path: String): Boolean
    @JvmStatic external fun check(url: String, source: String, type: String): Boolean
    @JvmStatic external fun cosmetics(url: String): String?
    @JvmStatic external fun generic(classes: String, ids: String, exceptions: String): String?
}
