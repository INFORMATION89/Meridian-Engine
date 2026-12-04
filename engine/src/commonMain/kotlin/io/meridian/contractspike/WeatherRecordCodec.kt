@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/** Versioned, bounded representation of one complete normalized forecast feature. */
internal object WeatherRecordCodec {
    private const val VERSION = 1
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_ITEMS = 65_536
    private const val MAX_STRING_BYTES = 4_096
    private const val MAX_DEPTH = 16

    fun encode(data: FeatureData): ByteArray {
        val record = Buffer().apply {
            writeInt(VERSION)
            text(data.feature.name)
            optional(data.timeZone) { text(it.id) }
            items(data.series) { series(it) }
        }
        require(record.size <= MAX_BYTES)
        val payload = record.readByteArray()
        return Buffer().apply {
            writeInt(checksum(payload, 0))
            write(payload)
        }.readByteArray()
    }

    fun decode(payload: ByteArray): FeatureData {
        require(payload.size in 8..(MAX_BYTES + 4))
        val input = Buffer().apply { write(payload) }
        require(input.readInt() == checksum(payload, 4))
        require(input.readInt() == VERSION)
        val feature = input.choice<WeatherFeature>()
        val zone = input.optional { TimeZoneId(text()) }
        val interner = ProvenanceInterner()
        val series = input.items { series(interner) }
        require(input.exhausted())
        return FeatureData(feature, zone, series)
    }

    private fun Buffer.series(series: Series) {
        text(series.quantity.id)
        text(series.unit.name)
        text(series.statistic.name)
        optional(series.vertical) { text(it.id) }
        optional(series.method) { method(it) }
        items(series.samples) { sample(it) }
    }

    private fun Buffer.series(interner: ProvenanceInterner): Series = Series(
        Quantity(text()), choice(), choice(), optional { VerticalReference(text()) }, optional { method() },
        items { sample(interner) },
    )

    private fun Buffer.sample(sample: Sample) {
        when (val time = sample.validTime) {
            is ValidTime.At -> {
                writeByte(0)
                writeLong(time.epochMillis)
            }
            is ValidTime.Interval -> {
                writeByte(1)
                writeLong(time.startEpochMillis)
                writeLong(time.endEpochMillis)
            }
            is ValidTime.LocalDay -> {
                writeByte(2)
                writeInt(time.date.year)
                writeInt(time.date.month)
                writeInt(time.date.day)
                writeLong(time.startEpochMillis)
                writeLong(time.endEpochMillis)
            }
        }
        when (val value = sample.value) {
            is SampleValue.Present -> {
                writeByte(0)
                number(value.value)
            }
            is SampleValue.Missing -> {
                writeByte(1)
                text(value.reason.name)
            }
        }
        text(sample.quality.name)
        provenance(sample.provenance, 0)
    }

    private fun Buffer.sample(interner: ProvenanceInterner): Sample {
        val time = when (readByte().toInt()) {
            0 -> ValidTime.At(readLong())
            1 -> ValidTime.Interval(readLong(), readLong())
            2 -> ValidTime.LocalDay(CalendarDate(readInt(), readInt(), readInt()), readLong(), readLong())
            else -> error("Invalid stored time.")
        }
        val value = when (readByte().toInt()) {
            0 -> SampleValue.Present(number())
            1 -> SampleValue.Missing(choice())
            else -> error("Invalid stored value.")
        }
        return Sample(time, value, choice(), provenance(interner, 0))
    }

    private fun Buffer.provenance(value: Provenance, depth: Int) {
        require(depth < MAX_DEPTH)
        text(value.nature.name)
        optional(value.source) {
            text(it.providerId)
            optional(it.productId) { text(it) }
            optional(it.productVersion) { text(it) }
            optional(it.stationId) { text(it) }
        }
        optional(value.issuedAtEpochMillis) { writeLong(it) }
        optional(value.retrieval) {
            writeLong(it.fetchedAtEpochMillis)
            writeLong(it.expiresAtEpochMillis)
            text(it.freshness.name)
        }
        optional(value.nativeResolution) {
            optional(it.timeStepMillis) { writeLong(it) }
            optional(it.gridSpacingMeters) { number(it) }
            optional(it.gridCell) { cell ->
                number(cell.latitude)
                number(cell.longitude)
                optional(cell.elevationMeters) { number(it) }
            }
        }
        when (val derivation = value.derivation) {
            Derivation.Native -> writeByte(0)
            is Derivation.Transformed -> {
                writeByte(1)
                text(derivation.kind.name)
                method(derivation.method)
                provenance(derivation.input, depth + 1)
            }
            is Derivation.Combined -> {
                writeByte(2)
                method(derivation.method)
                items(derivation.contributions) {
                    provenance(it.input, depth + 1)
                    optional(it.weight) { number(it) }
                }
            }
        }
    }

    private fun Buffer.provenance(interner: ProvenanceInterner, depth: Int): Provenance {
        require(depth < MAX_DEPTH)
        val nature = choice<DataNature>()
        val source = optional {
            SourceIdentity(text(), optional { text() }, optional { text() }, optional { text() })
        }
        val issued = optional { readLong() }
        val retrieval = optional { Retrieval(readLong(), readLong(), choice()) }
        val resolution = optional {
            NativeResolution(
                optional { readLong() },
                optional { number() },
                optional { GridCell(number(), number(), optional { number() }) },
            )
        }
        val derivation = when (readByte().toInt()) {
            0 -> Derivation.Native
            1 -> Derivation.Transformed(choice(), method(), provenance(interner, depth + 1))
            2 -> Derivation.Combined(method(), items {
                Contribution(provenance(interner, depth + 1), optional { number() })
            })
            else -> error("Invalid stored derivation.")
        }
        return interner.intern(Provenance(nature, source, issued, retrieval, resolution, derivation))
    }

    private fun Buffer.method(method: MethodId) {
        text(method.id)
        text(method.version)
    }

    private fun Buffer.method(): MethodId = MethodId(text(), text())
    private fun Buffer.number(value: Double) = writeLong(value.toBits())
    private fun Buffer.number(): Double = Double.fromBits(readLong())

    private fun Buffer.text(value: String) {
        val bytes = value.encodeToByteArray()
        require(bytes.size <= MAX_STRING_BYTES)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun Buffer.text(): String {
        val size = readInt()
        require(size in 0..MAX_STRING_BYTES)
        return readByteArray(size).decodeToString(throwOnInvalidSequence = true)
    }

    private inline fun <reified T : Enum<T>> Buffer.choice(): T = enumValueOf<T>(text())

    private inline fun <T> Buffer.optional(value: T?, writeValue: Buffer.(T) -> Unit) {
        writeByte(if (value == null) 0 else 1)
        if (value != null) writeValue(value)
    }

    private inline fun <T> Buffer.optional(readValue: Buffer.() -> T): T? = when (readByte().toInt()) {
        0 -> null
        1 -> readValue()
        else -> error("Invalid stored optional value.")
    }

    private inline fun <T> Buffer.items(values: List<T>, writeValue: Buffer.(T) -> Unit) {
        require(values.size <= MAX_ITEMS)
        writeInt(values.size)
        for (value in values) writeValue(value)
    }

    private inline fun <T> Buffer.items(readValue: Buffer.() -> T): List<T> {
        val count = readInt()
        require(count in 0..MAX_ITEMS && count <= size)
        return List(count) { readValue() }
    }

    private val crc32 = IntArray(256) { input ->
        var crc = input
        repeat(8) { crc = (crc ushr 1) xor (if ((crc and 1) == 0) 0 else 0xEDB88320.toInt()) }
        crc
    }

    private fun checksum(bytes: ByteArray, start: Int): Int {
        var crc = -1
        for (i in start until bytes.size) {
            crc = (crc ushr 8) xor crc32[(crc xor bytes[i].toInt()) and 0xFF]
        }
        return crc.inv()
    }
}
