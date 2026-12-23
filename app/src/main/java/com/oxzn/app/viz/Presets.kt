package com.oxzn.app.viz

enum class Base(val gpu: Boolean, val usesCover: Boolean = false) {
    // GPU (AGSL, Android 13+)
    PLASMA(true), KALEIDO(true), CKALEIDO(true, true), CLIQUID(true, true), CGLITCH(true, true), CSWIRL(true, true),
    HALFTONE(true, true), DROSTE(true, true), VORONOI(true), MOIRE(true), GYROID(true), JULIA(true), TRUCHET(true),
    METABALLS(true), STARS(true), AURORA(true), HEX(true), RASTER(true), CHLADNI(true), QUASI(true),
    // Canvas (every phone)
    RBARS(false), LISSA(false), RIDGE(false), HARMONO(false), SUPERF(false), ATTRACT(false), PHYLLO(false),
    EPI(false), WILD(false, true), DRIPS(false), POLYTUN(false),
    // second wave: engines that show time, not just the moment
    SPECTRO(false), SLIT(false), VSCOPE(false), BEATGRID(false), ORRERY(false), LETTERS(false),
    TOPO(true), BEATRING(true), DITHER(true, true),
}

/** Fixed palettes (vivid, deep, light). Index 0 means "pull it from the cover". */
object Palettes {
    val names = listOf("COVER", "ACID", "THERMAL", "ULTRAVIOLET", "MONO INK", "SAFETY", "CYAN BLEED", "VAPOR", "INFRARED", "OIL SLICK")
    val list: List<IntArray?> = listOf(
        null,
        intArrayOf(0xFFCCFF00.toInt(), 0xFF0A0A0B.toInt(), 0xFFEDE9E0.toInt()),
        intArrayOf(0xFFFF4A1C.toInt(), 0xFF1A0640.toInt(), 0xFFFFE45C.toInt()),
        intArrayOf(0xFFFF2BD6.toInt(), 0xFF12002E.toInt(), 0xFF5CF2FF.toInt()),
        intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF8A8A8A.toInt()),
        intArrayOf(0xFFFF6A00.toInt(), 0xFF0B1A3A.toInt(), 0xFFF5ECD7.toInt()),
        intArrayOf(0xFF00F0FF.toInt(), 0xFF020306.toInt(), 0xFFFF3D8B.toInt()),
        intArrayOf(0xFFFF71CE.toInt(), 0xFF05103A.toInt(), 0xFF01CDFE.toInt()),
        intArrayOf(0xFFFF1E3C.toInt(), 0xFF000000.toInt(), 0xFFFFB000.toInt()),
        intArrayOf(0xFF7CFFCB.toInt(), 0xFF140A2E.toInt(), 0xFFFF9DE2.toInt()),
    )
}

data class Preset(
    val id: Int,
    val name: String,
    val base: Base,
    val sym: Float,
    val k1: Float,
    val k2: Float,
    val k3: Float,
    val pal: Int,
) {
    val number get() = "#%03d".format(id)
}

object Presets {
    private val names: List<Pair<Base, List<String>>> = listOf(
        Base.PLASMA to listOf("INK IN WATER", "OIL SLICK", "MOLTEN CHROME", "NEBULA DUST", "INFRARED BLOOM"),
        Base.KALEIDO to listOf("SACRED GEOMETRY", "ACID CATHEDRAL", "TWELVEFOLD PRAYER", "MANDALA ENGINE", "HEX TEMPLE", "OCTO SHRINE"),
        Base.CKALEIDO to listOf("BROKEN MIRROR", "SHARD CHURCH", "COVER MANDALA", "MIRROR BOMB", "STICKER PRISM", "GLASS SAINT"),
        Base.CLIQUID to listOf("MELT", "WET PAINT", "FERROFLUID FACE", "DRIP SLIDE"),
        Base.CGLITCH to listOf("DATAMOSH", "VHS ROT", "PIXEL SORT", "STUTTER EDIT"),
        Base.CSWIRL to listOf("VORTEX", "DRAIN", "WHIRLPOOL"),
        Base.HALFTONE to listOf("RISOGRAPH", "HALFTONE", "MISREGISTER", "XEROX GRAIN"),
        Base.DROSTE to listOf("DROSTE", "INFINITE ZOOM", "RECURSION"),
        Base.VORONOI to listOf("VORONOI CELLS", "CRACKED GLAZE", "CELL DIVISION", "FROSTED GLASS"),
        Base.MOIRE to listOf("MOIRE", "RILEY STRIPES", "OP ART", "INTERFERENCE"),
        Base.GYROID to listOf("GYROID", "CHROME TUNNEL", "SDF CAVERN"),
        Base.JULIA to listOf("JULIA", "MANDEL BLOOM", "FATOU DUST", "SIEGEL DISK"),
        Base.TRUCHET to listOf("TRUCHET", "MAZE RUNNER", "PIPE DREAM"),
        Base.METABALLS to listOf("METABALLS", "LAVA LAMP", "MERCURY"),
        Base.STARS to listOf("HYPERSPACE", "STAR WARP", "DUST STORM"),
        Base.AURORA to listOf("AURORA", "NORTHERN WIRE", "CURTAIN CALL"),
        Base.HEX to listOf("HEX PULSE", "BEEHIVE"),
        Base.RASTER to listOf("RASTER BARS", "CRT BLOOM", "SYNTHWAVE GRID"),
        Base.CHLADNI to listOf("CHLADNI", "CYMATICS", "STANDING WAVE"),
        Base.QUASI to listOf("QUASICRYSTAL", "PENROSE GHOST", "SEVENFOLD"),
        Base.RBARS to listOf("SPECTRUM ROSE", "RADIAL BARS", "SUNBURST"),
        Base.LISSA to listOf("LISSAJOUS", "PHOSPHOR XY", "OSCILLOSCOPE"),
        Base.RIDGE to listOf("RIDGELINES", "TOPOGRAPHY"),
        Base.HARMONO to listOf("HARMONOGRAPH", "SPIROGRAPH", "PENDULUM"),
        Base.SUPERF to listOf("SUPERFORMULA", "ROSE CURVE", "STARFISH"),
        Base.ATTRACT to listOf("CLIFFORD", "DE JONG", "STRANGE ATTRACTOR"),
        Base.PHYLLO to listOf("PHYLLOTAXIS", "GOLDEN SPIRAL"),
        Base.EPI to listOf("EPICYCLES", "FOURIER"),
        Base.WILD to listOf("WILDSTYLE", "THROW-UP"),
        Base.DRIPS to listOf("DRIP BARS", "OVERSPRAY"),
        Base.POLYTUN to listOf("POLYGON TUNNEL", "BAUHAUS"),
        Base.SPECTRO to listOf("SPECTROGRAM", "WATERFALL"),
        Base.SLIT to listOf("SLIT-SCAN", "TIME SMEAR"),
        Base.VSCOPE to listOf("VECTORSCOPE", "PHOSPHOR DUST"),
        Base.BEATGRID to listOf("BEAT GRID", "ONSET SPARKS"),
        Base.ORRERY to listOf("ORRERY", "SIX BODIES"),
        Base.LETTERS to listOf("TYPE QUAKE", "LETTER RIOT"),
        Base.TOPO to listOf("CONTOUR MAP", "ISOBARS"),
        Base.BEATRING to listOf("ON THE ONE", "BEAT TUNNEL"),
        Base.DITHER to listOf("1-BIT COVER", "DITHER PRINT"),
    )

    private val syms = floatArrayOf(6f, 8f, 12f, 4f, 5f, 3f, 10f, 7f)
    // a varied, hand-shuffled palette order so neighbours never look alike
    private val palOrder = intArrayOf(0, 1, 3, 0, 2, 6, 7, 0, 5, 9, 4, 0, 8, 3, 1, 0, 6, 2, 9, 7)

    val all: List<Preset> by lazy {
        val out = ArrayList<Preset>()
        var id = 1
        for ((base, list) in names) {
            list.forEachIndexed { i, name ->
                val seed = id * 0.6180339f
                out += Preset(
                    id = id,
                    name = name,
                    base = base,
                    sym = syms[(id + i) % syms.size],
                    k1 = (seed * 1.7f + i * 0.31f) % 1f,
                    k2 = (seed * 2.3f + i * 0.17f + 0.2f) % 1f,
                    k3 = if (list.size > 1) i / (list.size - 1f) else 0.5f,
                    pal = if (base.usesCover) (if (i % 2 == 0) 0 else palOrder[id % palOrder.size]) else palOrder[(id * 7) % palOrder.size],
                )
                id++
            }
        }
        out
    }

    /** how intense an engine feels, 0 calm and slow to 1 hard and busy; MATCH THE MUSIC picks by this */
    fun heat(p: Preset): Float = when (p.base) {
        Base.AURORA -> 0.08f; Base.STARS -> 0.12f; Base.ORRERY -> 0.18f; Base.PLASMA -> 0.22f; Base.TOPO -> 0.22f
        Base.LISSA -> 0.25f; Base.PHYLLO -> 0.28f; Base.CHLADNI -> 0.3f; Base.VORONOI -> 0.3f; Base.EPI -> 0.32f
        Base.HARMONO -> 0.34f; Base.QUASI -> 0.35f; Base.JULIA -> 0.36f; Base.METABALLS -> 0.38f; Base.MOIRE -> 0.4f
        Base.VSCOPE -> 0.4f; Base.ATTRACT -> 0.42f; Base.CLIQUID -> 0.42f; Base.TRUCHET -> 0.44f; Base.HEX -> 0.45f
        Base.SLIT -> 0.46f; Base.GYROID -> 0.48f; Base.DRIPS -> 0.48f; Base.HALFTONE -> 0.5f; Base.SUPERF -> 0.52f
        Base.SPECTRO -> 0.52f; Base.DITHER -> 0.55f; Base.RIDGE -> 0.58f; Base.RASTER -> 0.6f; Base.CSWIRL -> 0.62f
        Base.DROSTE -> 0.64f; Base.KALEIDO -> 0.68f; Base.LETTERS -> 0.7f; Base.CKALEIDO -> 0.74f; Base.POLYTUN -> 0.76f
        Base.RBARS -> 0.8f; Base.BEATGRID -> 0.86f; Base.BEATRING -> 0.88f; Base.WILD -> 0.92f; Base.CGLITCH -> 0.96f
    }

    fun available(gpu: Boolean) = if (gpu) all else all.filter { !it.base.gpu }
}
