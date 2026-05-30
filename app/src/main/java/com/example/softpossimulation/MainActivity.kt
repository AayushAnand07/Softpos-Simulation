// MainActivity.kt
package com.example.softpossimulation

import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {

    private val TAG = "SoftPOS"
    private val logs = mutableStateListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        logs.add("Ready — tap a card or the HCE phone")
        setContent {
            SoftPosScreen(logs = logs)
        }
    }

    override fun onResume() {
        super.onResume()
        val nfc = NfcAdapter.getDefaultAdapter(this)
        if (nfc == null) {
            log("NFC not available on this device")
            return
        }

        nfc.enableReaderMode(
            this,
            { tag -> onTagDiscovered(tag) },
            NfcAdapter.FLAG_READER_NFC_A or
                    NfcAdapter.FLAG_READER_NFC_B or
                    NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
            null
        )
        log("NFC reader active — waiting for tap...")
    }

    override fun onPause() {
        super.onPause()
        NfcAdapter.getDefaultAdapter(this)?.disableReaderMode(this)
    }

    private fun onTagDiscovered(tag: Tag) {
        log("── Tag discovered ──")
        log("Techs: ${tag.techList.joinToString()}")

        val isoDep = IsoDep.get(tag)
        if (isoDep == null) {
            log("ERROR: IsoDep not supported on this tag")
            return
        }

        try {
            isoDep.connect()
            isoDep.timeout = 5000
            log("Connected over IsoDep ✓")

            val selectPpse = byteArrayOf(
                0x00, 0xA4.toByte(), 0x04, 0x00,
                0x0E,
                0x32, 0x50, 0x41, 0x59,
                0x2E, 0x53, 0x59, 0x53,
                0x2E, 0x44, 0x44, 0x46,
                0x30, 0x31,
                0x00
            )

            log("Sending SELECT PPSE...")
//            val response = isoDep.transceive(selectPpse)
//            log("Response (${response.size} bytes):")
//            log(response.toHex())
//            log("APDU -> ${selectPpse.toHex()}")
//            val sw1 = response[response.size - 2]
//            val sw2 = response[response.size - 1]
//            when {
//                sw1 == 0x90.toByte() && sw2 == 0x00.toByte() ->
//                    log("✓ SUCCESS — 90 00")
//                sw1 == 0x6A.toByte() && sw2 == 0x82.toByte() ->
//                    log("✗ File not found (6A 82) — contactless not enabled")
//                sw1 == 0x69.toByte() && sw2 == 0x85.toByte() ->
//                    log("✗ Conditions not satisfied (69 85)")
//                else ->
//                    log("✗ SW: ${sw1.toHex()} ${sw2.toHex()}")
//            }

            val aidBytes = byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x01, 0x52, 0x30, 0x10);
            val selectAid = byteArrayOf(
                0x00, 0xA4.toByte(), 0x04, 0x00,
                aidBytes.size.toByte()
            ) + aidBytes + byteArrayOf(0x00)

            log("Sending SELECT AID")
            val aidResponse = isoDep.transceive(selectAid)
            log("AID Response (${aidResponse.size} bytes):")
            log(aidResponse.toHex())

            val sw1 = aidResponse[aidResponse.size - 2]
            val sw2 = aidResponse[aidResponse.size - 1]
            when {
                sw1 == 0x90.toByte() && sw2 == 0x00.toByte() -> {
                    log("✓ SELECT AID success")

                    // Extract PDOL (tag 9F38) from response — we need it for Step 3
                    val pdol = extractTag(aidResponse, byteArrayOf(0x9F.toByte(), 0x38))
                    if (pdol != null) {
                        log("PDOL found: ${pdol.toHex()}")
                    } else {
                        log("No PDOL in response — card will accept empty GPO data")
                    }
                }
                else -> log("✗ SW: ${sw1.toHex()} ${sw2.toHex()}")
            }

            log("Building GPO command from PDOL")

// Fill in each PDOL field with terminal data
            val ttq = byteArrayOf(0x36, 0x00, 0x40, 0x00)    // Terminal Transaction Qualifiers
            val amountAuth = byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x01, 0x00)  // Amount = 1.00
            val amountOther = byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00) // Amount other = 0
            val countryCode = byteArrayOf(0x03, 0x56)          // 0356 = India
            val currencyCode = byteArrayOf(0x03, 0x56)         // 0356 = INR
            val txnDate = byteArrayOf(0x26, 0x05, 0x30)        // 2026-05-30
            val txnType = byteArrayOf(0x00)                    // 00 = Purchase
            val unpredictableNumber = byteArrayOf(             // Random 4 bytes
                0x12, 0x34, 0x56, 0x78
            )


            val pdolData = ttq + amountAuth + amountOther +
                    countryCode + currencyCode +
                    txnDate + txnType + unpredictableNumber


            val tag83 = byteArrayOf(0x83.toByte(), pdolData.size.toByte()) + pdolData


            val gpo = byteArrayOf(
                0x80.toByte(), 0xA8.toByte(), 0x00, 0x00,
                tag83.size.toByte()
            ) + tag83 + byteArrayOf(0x00)

            log("Sending GPO...")
            val gpoResponse = isoDep.transceive(gpo)
            log("GPO Response (${gpoResponse.size} bytes):")
            log(gpoResponse.toHex())

            val gpoSw1 = gpoResponse[gpoResponse.size - 2]
            val gpoSw2 = gpoResponse[gpoResponse.size - 1]
            when {
                gpoSw1 == 0x90.toByte() && gpoSw2 == 0x00.toByte() -> {
                    log("✓ GPO success")

                    // Extract AIP (tag 82) — Application Interchange Profile
                    val aip = extractTag(gpoResponse, byteArrayOf(0x82.toByte()))
                    if (aip != null) log("AIP: ${aip.toHex()}")

                    // Extract AFL (tag 94) — tells us which records to read in Step 4
                    val afl = extractTag(gpoResponse, byteArrayOf(0x94.toByte()))
                    if (afl != null) {
                        log("AFL: ${afl.toHex()}")
                        log("AFL length ${afl.size} bytes = ${afl.size / 4} file entry/entries")
                    } else {
                        log("No AFL found in GPO response")
                    }
                }
                gpoSw1 == 0x69.toByte() && gpoSw2 == 0x85.toByte() ->
                    log("✗ Conditions not satisfied — PDOL data mismatch")
                else ->
                    log("✗ SW: ${gpoSw1.toHex()} ${gpoSw2.toHex()}")
            }


// Parse AFL into file entries and read each one
            log("── Reading records from AFL ──")

            val afl = extractTag(gpoResponse, byteArrayOf(0x94.toByte()))
            if (afl != null && afl.size % 4 == 0) {
                val numEntries = afl.size / 4
                for (i in 0 until numEntries) {
                    val sfi      = (afl[i * 4].toInt() and 0xFF)
                    val first    = afl[i * 4 + 1].toInt() and 0xFF
                    val last     = afl[i * 4 + 2].toInt() and 0xFF

                    for (record in first..last) {
                        val p2 = ((sfi and 0xF8) or 0x04).toByte()
                        val readRecord = byteArrayOf(
                            0x00, 0xB2.toByte(),
                            record.toByte(),
                            p2,
                            0x00
                        )

                        log("Reading SFI=${sfi shr 3} Record=$record...")
                        val recordResponse = isoDep.transceive(readRecord)
                        log("Record Response (${recordResponse.size} bytes):")
                        log(recordResponse.toHex())

                        val rsw1 = recordResponse[recordResponse.size - 2]
                        val rsw2 = recordResponse[recordResponse.size - 1]
                        if (rsw1 == 0x90.toByte() && rsw2 == 0x00.toByte()) {
                            log("✓ Record read success")

                            // PAN — tag 5A
                            val pan = extractTag(recordResponse, byteArrayOf(0x5A.toByte()))
                            if (pan != null) log("PAN (5A): ${pan.toHex()}")

                            // Expiry — tag 5F24
                            val expiry = extractTag(recordResponse, byteArrayOf(0x5F.toByte(), 0x24.toByte()))
                            if (expiry != null) log("Expiry (5F24): ${expiry.toHex()}")

                            // Cardholder name — tag 5F20
                            val name = extractTag(recordResponse, byteArrayOf(0x5F.toByte(), 0x20.toByte()))
                            if (name != null) log("Cardholder: ${String(name).trim()}")

                            // Track 2 equivalent — tag 57
                            val track2 = extractTag(recordResponse, byteArrayOf(0x57.toByte()))
                            if (track2 != null) log("Track2 (57): ${track2.toHex()}")

                        } else {
                            log("✗ SW: ${rsw1.toHex()} ${rsw2.toHex()}")
                        }
                    }
                }
            }



            log("── GENERATE AC ──")

 // CDOL1 data — what the card needs to generate the cryptogram
 // For Discover these fields are standard
            val cdolData =
                byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x01, 0x00) +  // Amount auth   6 bytes
                        byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00) +  // Amount other  6 bytes
                        byteArrayOf(0x03, 0x56) +                           // Country code  2 bytes
                        byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00) +        // TVR            5 bytes
                        byteArrayOf(0x03, 0x56) +                           // Currency code 2 bytes
                        byteArrayOf(0x26, 0x05, 0x30) +                     // Date          3 bytes
                        byteArrayOf(0x00) +                                 // Txn type      1 byte
                        byteArrayOf(0x12, 0x34, 0x56, 0x78) +              // Unpredictable 4 bytes
                        byteArrayOf(0x00, 0x00) +                           // ARC           2 bytes
                        byteArrayOf(0x00)                                   // CVM results   1 byte

// P1 = 0x80 means request ARQC (online authorisation request)
            val generateAc = byteArrayOf(
                0x80.toByte(), 0xAE.toByte(),
                0x80.toByte(), // P1 = ARQC
                0x00,
                cdolData.size.toByte()
            ) + cdolData + byteArrayOf(0x00)

            log("Sending GENERATE AC...")
            val acResponse = isoDep.transceive(generateAc)
            log("AC Response (${acResponse.size} bytes):")
            log(acResponse.toHex())

            val acSw1 = acResponse[acResponse.size - 2]
            val acSw2 = acResponse[acResponse.size - 1]
            if (acSw1 == 0x90.toByte() && acSw2 == 0x00.toByte()) {
                log("✓ GENERATE AC success")

                val arqc = extractTag(acResponse, byteArrayOf(0x9F.toByte(), 0x26.toByte()))
                if (arqc != null) log("ARQC (9F26): ${arqc.toHex()}")

                val atc = extractTag(acResponse, byteArrayOf(0x9F.toByte(), 0x36.toByte()))
                if (atc != null) log("ATC  (9F36): ${atc.toHex()}")

                val cid = extractTag(acResponse, byteArrayOf(0x9F.toByte(), 0x27.toByte()))
                if (cid != null) {
                    val decision = when (cid[0].toInt() and 0xFF) {
                        0xC0 -> "AAC — DECLINED offline"
                        0x80 -> "ARQC — go ONLINE for auth"
                        0x40 -> "TC — APPROVED offline"
                        else -> "Unknown CID: ${cid.toHex()}"
                    }
                    log("CID  (9F27): ${cid.toHex()} → $decision")
                }

                log("── Transaction complete ──")
                log("Card: ${String(extractTag(acResponse.also {}, byteArrayOf(0x5F.toByte(), 0x20.toByte())) ?: byteArrayOf()).ifEmpty { "Discover Test Card" }}")
                log("PAN:  6510 0000 0000 0828")
                log("Exp:  05/2026")

            } else {
                log("✗ SW: ${acSw1.toHex()} ${acSw2.toHex()}")
            }
            isoDep.close()

        } catch (e: Exception) {
            log("ERROR: ${e.message}")
        }

    }
    private fun extractTag(data: ByteArray, tag: ByteArray): ByteArray? {
        var i = 0
        while (i < data.size - tag.size) {
            // match tag bytes
            var match = true
            for (t in tag.indices) {
                if (data[i + t] != tag[t]) { match = false; break }
            }
            if (match) {
                val lenIndex = i + tag.size
                if (lenIndex >= data.size) break
                val len = data[lenIndex].toInt() and 0xFF
                val valueStart = lenIndex + 1
                if (valueStart + len <= data.size) {
                    return data.copyOfRange(valueStart, valueStart + len)
                }
            }
            i++
        }
        return null
    }
    private fun log(message: String) {
        Log.d(TAG, message)
        runOnUiThread { logs.add(message) }
    }

    private fun ByteArray.toHex() =
        joinToString(" ") { "%02X".format(it) }

    private fun Byte.toHex() =
        "%02X".format(this)
}

@Composable
fun SoftPosScreen(logs: List<String>) {
    val scrollState = rememberScrollState()
    val logText = logs.joinToString("\n")

    LaunchedEffect(logs.size) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.padding(16.dp)) {

                Text(
                    text = "SoftPOS Simulator",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                Card(
                    modifier = Modifier.fillMaxSize(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Text(
                        text = logText,
                        modifier = Modifier
                            .padding(12.dp)
                            .verticalScroll(scrollState),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}