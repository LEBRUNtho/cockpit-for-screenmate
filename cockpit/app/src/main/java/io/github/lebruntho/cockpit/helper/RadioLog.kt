package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.tr
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Journal radio (06/12/2026) : un relevé toutes les [PERIOD_MS] de l'état du réseau mobile, pour savoir en roulant
 * quelles bandes le modem accroche vraiment et quel débit passe. LECTURE SEULE : « dumpsys telephony.registry » et
 * /proc/net/dev ; rien n'est écrit vers le modem, aucun trafic n'est généré, aucun réveil (un simple fil qui dort :
 * boîtier éteint = pas de relevé).
 *
 * Une ligne par relevé dans [FILE] (à côté du journal de l'assistant), fichier tournant ([MAX_BYTES], un « .1 ») :
 *   2026-01-01 12:00:00 Mobile LTE b3 earfcn=1300 pci=100 rsrp=-108 rsrq=-16 snr=-4 ca=0 porteuses=1 v=0 rx=12 tx=3 faible
 * (rx / tx en kbit/s observés depuis le relevé précédent, v = vitesse de la voiture ou « ? »).
 *
 * Mesure de débit ACTIVE (06/12) : un téléchargement de [TEST_BYTES] octets ([TEST_URL], 10 s au
 * plus) toutes les [TEST_PARKED_MS] à l'arrêt, [TEST_MOVING_MS] en roulant, seulement si la liaison par défaut est la
 * SIM et si l'interrupteur ⚙ > Avancé « Mesures de débit » est actif ([setTests], fichier témoin [ON_FILE]).
 * Volume : 12 Mo/h à l'arrêt, 30 Mo/h en roulant. La ligne porte alors « debit=3.9 rep=0.21 » (Mbit/s, secondes
 * avant le premier octet), « debit=echec » si rien n'arrive ; « occupe=1 » = du trafic passait déjà (vidéo) juste
 * avant, mesure à écarter. Sans mesure : « debit=- ».
 * L'analyse du texte est pure et testée sur JVM ([parse], [band], [quality], [line]).
 */
object RadioLog {
    const val PERIOD_MS = 30_000L
    const val MAX_BYTES = 2_000_000L
    const val FILE = "radio.log"
    const val ON_FILE = "radio-mesures.on"
    const val TEST_BYTES = 1_000_000
    const val TEST_URL = "https://speed.cloudflare.com/__down?bytes=$TEST_BYTES"
    const val TEST_PARKED_MS = 300_000L
    const val TEST_MOVING_MS = 120_000L
    /** Trafic déjà présent (kbit/s reçus sur le relevé précédent) au-delà duquel la mesure est marquée « occupe ». */
    const val BUSY_KBIT = 300L

    /** Résultat d'une mesure : [mbit] nul = échec ; [firstByteS] = temps de réponse. */
    data class Test(val mbit: Double?, val firstByteS: Double?, val busy: Boolean)

    /** Lit la sortie de curl « octets temps_total temps_premier_octet ». Moins de 50 ko reçus = échec. */
    fun parseTest(out: String, busy: Boolean): Test {
        val p = out.trim().split(Regex("\\s+"))
        val bytes = p.getOrNull(0)?.toDoubleOrNull(); val total = p.getOrNull(1)?.replace(',', '.')?.toDoubleOrNull()
        val first = p.getOrNull(2)?.replace(',', '.')?.toDoubleOrNull()
        if (bytes == null || total == null || bytes < 50_000 || total <= 0.0) return Test(null, first?.takeIf { it > 0 }, busy)
        // Débit sur la phase de transfert seule (le temps de réponse est compté à part).
        val dur = (total - (first ?: 0.0)).takeIf { it > 0.05 } ?: total
        return Test(bytes * 8 / 1e6 / dur, first, busy)
    }

    /** Une mesure est-elle due ? [sinceMs] depuis la précédente (null = jamais), voiture en mouvement ou non. */
    fun testDue(sinceMs: Long?, moving: Boolean): Boolean = sinceMs == null || sinceMs >= (if (moving) TEST_MOVING_MS else TEST_PARKED_MS) - 5_000

    fun testField(t: Test?): String = when {
        t == null -> "debit=-"
        t.mbit == null -> "debit=echec rep=${t.firstByteS?.let { "%.2f".format(Locale.ROOT, it) } ?: "?"} occupe=${if (t.busy) 1 else 0}"
        else -> "debit=${"%.1f".format(Locale.ROOT, t.mbit)} rep=${t.firstByteS?.let { "%.2f".format(Locale.ROOT, it) } ?: "?"} occupe=${if (t.busy) 1 else 0}"
    }

    data class Radio(
        val operator: String?, val type: String?, val earfcn: Int?, val pci: Int?,
        val rsrp: Int?, val rsrq: Int?, val snr: Int?, val ca: Boolean?, val carriers: Int, val carrierBands: List<Int>,
    )

    private fun String.int(re: String): Int? = Regex(re).find(this)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it != Int.MAX_VALUE }

    /** Lit la sortie de « dumpsys telephony.registry » (premier téléphone). Champs absents = null. */
    fun parse(dump: String): Radio {
        val ss = dump.lineSequence().firstOrNull { "mServiceState=" in it } ?: ""
        val sig = dump.lineSequence().firstOrNull { "mSignalStrength=" in it } ?: ""
        val pcc = dump.lineSequence().firstOrNull { "mPhysicalChannelConfigs=" in it } ?: ""
        val nr = "primary=CellSignalStrengthNr" in sig
        val lte = sig.substringAfter("mLte=", "").substringBefore(",mNr=")
        val nrs = sig.substringAfter("mNr=", "")
        val configs = Regex("""mConnectionStatus=(\w+)""").findAll(pcc).count()
        return Radio(
            operator = Regex("""mOperatorAlphaShort=([^,}]*)""").find(ss)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it != "null" },
            type = Regex("""getRilDataRadioTechnology=\d+\(([^)]*)\)""").find(ss)?.groupValues?.get(1),
            earfcn = ss.int("""mChannelNumber=(-?\d+)""")?.takeIf { it >= 0 },
            pci = pcc.int("""mPhysicalCellId=(-?\d+)""")?.takeIf { it >= 0 },
            rsrp = if (nr) nrs.int("""ssRsrp = (-?\d+)""") else lte.int("""rsrp=(-?\d+)"""),
            rsrq = if (nr) nrs.int("""ssRsrq = (-?\d+)""") else lte.int("""rsrq=(-?\d+)"""),
            snr = if (nr) nrs.int("""ssSinr = (-?\d+)""") else lte.int("""rssnr=(-?\d+)"""),
            ca = Regex("""isUsingCarrierAggregation=(true|false)""").find(ss)?.groupValues?.get(1)?.let { it == "true" },
            carriers = configs,
            carrierBands = Regex("""mBand=(\d+)""").findAll(pcc).mapNotNull { it.groupValues[1].toIntOrNull()?.takeIf { b -> b > 0 } }.toList(),
        )
    }

    /** Bande LTE d'un EARFCN descendant (bandes utiles en France et voisines) ; 0 = inconnue. */
    fun band(earfcn: Int?): Int = when (earfcn) {
        null -> 0
        in 0..599 -> 1
        in 1200..1949 -> 3
        in 2750..3449 -> 7
        in 3450..3799 -> 8
        in 6150..6449 -> 20
        in 9210..9659 -> 28
        in 9870..9919 -> 32
        in 37750..38249 -> 38
        in 38650..39649 -> 40
        else -> 0
    }

    /** Qualité en un mot, d'après la puissance (rsrp) et surtout le rapport signal/bruit (snr), qui fait le débit. */
    fun quality(r: Radio): String = when {
        r.rsrp == null && r.snr == null -> "inconnue"
        (r.rsrp ?: -100) < -112 || (r.snr ?: 5) < 2 -> "faible"
        (r.rsrp ?: -100) >= -98 && (r.snr ?: 5) >= 10 -> "bonne"
        else -> "moyenne"
    }

    private fun v(x: Any?) = x?.toString() ?: "?"

    /** La ligne du journal (sans l'heure). [rxKbit] / [txKbit] : débit observé depuis le relevé précédent, null au premier. */
    fun line(r: Radio, speed: String?, rxKbit: Long?, txKbit: Long?, test: Test? = null): String = base(r, speed, rxKbit, txKbit) + " " + testField(test)

    private fun base(r: Radio, speed: String?, rxKbit: Long?, txKbit: Long?): String {
        val b = band(r.earfcn)
        val bands = if (r.carrierBands.isEmpty()) "" else r.carrierBands.joinToString("+", prefix = "[", postfix = "]")
        return "${v(r.operator).replace(' ', '_')} ${v(r.type)} b${if (b > 0) b.toString() else "?"} earfcn=${v(r.earfcn)} pci=${v(r.pci)} " +
            "rsrp=${v(r.rsrp)} rsrq=${v(r.rsrq)} snr=${v(r.snr)} ca=${when (r.ca) { true -> 1; false -> 0; null -> "?" }} " +
            "porteuses=${r.carriers}$bands v=${speed ?: "?"} rx=${v(rxKbit)} tx=${v(txKbit)} ${quality(r)}"
    }

    /** Phrase pour ⚙ > Avancé > Réseau mobile, tirée d'une ligne du journal. */
    fun summary(line: String?, lastTest: String? = null): String {
        val p = line?.trim()?.split(' ')?.filter { it.isNotEmpty() } ?: return tr("no reading yet", "pas encore de relevé")
        if (p.size < 15) return tr("no reading yet", "pas encore de relevé")
        fun f(k: String) = p.firstOrNull { it.startsWith("$k=") }?.substringAfter('=') ?: "?"
        val band = p[4].removePrefix("b")
        val word = p.firstOrNull { it in setOf("bonne", "moyenne", "faible", "inconnue") } ?: "inconnue"
        val t = lastTest?.trim()?.split(' ')
        val rate = t?.firstOrNull { it.startsWith("debit=") }?.substringAfter('=')
        val measured = when (rate) { null, "-" -> tr("no speed test yet", "pas encore de mesure de débit"); "echec" -> tr("last test failed at ${t[1].take(5)}", "dernière mesure : échec à ${t[1].take(5)}"); else -> tr("last measured speed: $rate Mbit/s at ${t[1].take(5)}", "dernier débit mesuré : $rate Mbit/s à ${t[1].take(5)}") }
        return "${p[2].replace('_', ' ')} ${p[3]}, ${tr("band", "bande")} $band, ${tr("reception", "réception")} ${when (word) { "bonne" -> tr("good", word); "moyenne" -> tr("fair", word); "faible" -> tr("weak", word); else -> tr("unknown", word) }}, $measured " +
            "(rsrp ${f("rsrp")}, rsrq ${f("rsrq")}, snr ${f("snr")}, ${if (f("ca") == "1") "${tr("aggregation", "agrégation")} ${f("porteuses")}" else tr("no aggregation", "sans agrégation")}, " +
            tr("received ${f("rx")} kbit/s, sent ${f("tx")} kbit/s at ${p[1].take(5)})", "reçu ${f("rx")} kbit/s, émis ${f("tx")} kbit/s à ${p[1].take(5)})")
    }

    /** Octets reçus / émis cumulés des interfaces mobiles (rmnet*) dans le texte de /proc/net/dev. */
    fun mobileBytes(procNetDev: String): Pair<Long, Long> {
        var rx = 0L; var tx = 0L
        for (l in procNetDev.lineSequence()) {
            val name = l.substringBefore(':', "").trim()
            if (!name.startsWith("rmnet")) continue
            val f = l.substringAfter(':').trim().split(Regex("\\s+"))
            rx += f.getOrNull(0)?.toLongOrNull() ?: 0L
            tx += f.getOrNull(8)?.toLongOrNull() ?: 0L
        }
        return rx to tx
    }

    // ---------- boucle (assistant) ----------
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    @Volatile var last: String? = null; private set
    /** Dernière ligne qui porte une mesure de débit. */
    @Volatile var lastTest: String? = null; private set
    @Volatile private var dirRef: File? = null

    /** Interrupteur « Mesures de débit » (persistant : fichier témoin quand elles sont actives ; coupées par défaut). */
    fun setTests(on: Boolean): Boolean {
        val f = File(dirRef ?: return false, ON_FILE)
        if (on) runCatching { f.writeText("actif\n") } else f.delete()
        return f.exists()
    }
    fun testsOn(): Boolean = dirRef?.let { File(it, ON_FILE).exists() } ?: false

    /** La liaison par défaut passe-t-elle par la SIM ? (route vers Internet sur une interface rmnet). */
    private fun onMobile(): Boolean = Regex("""dev\s+rmnet""").containsMatchIn(Shell.run("ip", "route", "get", "1.1.1.1", timeoutMs = 3000).out)

    /** Boucle sans fin, sur son propre fil. [speed] : vitesse de la voiture en clair, ou null. Ne lève jamais. */
    fun loop(dir: File, speed: () -> String?) {
        val file = File(dir, FILE)
        dirRef = dir
        var prev: Triple<Long, Long, Long>? = null   // rx, tx, instant (ms)
        var testedAt: Long? = null
        while (true) {
            runCatching {
                val r = parse(Shell.run("dumpsys", "telephony.registry", timeoutMs = 5000).out)
                val (rx, tx) = mobileBytes(runCatching { File("/proc/net/dev").readText() }.getOrDefault(""))
                val now = android.os.SystemClock.elapsedRealtime()
                val dt = prev?.let { now - it.third }?.takeIf { it > 0 }
                val rxK = if (dt != null && rx >= prev!!.first) (rx - prev!!.first) * 8 / dt else null
                val txK = if (dt != null && tx >= prev!!.second) (tx - prev!!.second) * 8 / dt else null
                val sp = runCatching(speed).getOrNull()
                val moving = (sp?.toDoubleOrNull() ?: 0.0) > 0.0
                var test: Test? = null
                if (testsOn() && testDue(testedAt?.let { now - it }, moving) && onMobile()) {
                    testedAt = now
                    val out = Shell.run("curl", "-s", "-o", "/dev/null", "-m", "10", "-w", "%{size_download} %{time_total} %{time_starttransfer}", TEST_URL, timeoutMs = 13_000).out
                    test = parseTest(out, busy = (rxK ?: 0L) > BUSY_KBIT)
                }
                // Compteurs relus APRÈS la mesure : ses propres octets ne comptent pas dans le « rx » du relevé suivant.
                prev = if (test == null) Triple(rx, tx, now) else mobileBytes(runCatching { File("/proc/net/dev").readText() }.getOrDefault("")).let { Triple(it.first, it.second, android.os.SystemClock.elapsedRealtime()) }
                val l = "${LocalDateTime.now().format(fmt)} ${line(r, sp, rxK, txK, test)}"
                last = l
                if (test != null) lastTest = l
                if (file.length() > MAX_BYTES) { val old = File(dir, "$FILE.1"); old.delete(); file.renameTo(old) }
                file.appendText(l + "\n")
            }
            runCatching { Thread.sleep(PERIOD_MS) }
        }
    }
}
