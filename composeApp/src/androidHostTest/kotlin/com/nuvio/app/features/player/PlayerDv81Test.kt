package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Conversao DV perfil 7 -> 8.1 (PlayerDv81.android.kt). Os RPUs sao dos
 * arquivos de teste do dovi_tool (github.com/quietvoid/dovi_tool,
 * assets/tests, MIT License, Copyright (c) quietvoid); cada resultado
 * esperado e o que a conversao mode 2 do dovi_tool escreve p/ aquele
 * RPU. Credito tambem no NOTICE.md.
 */
class PlayerDv81Test {

    private class Vector(
        val name: String,
        val source: ByteArray,
        val expected81: ByteArray,
    )

    private val vectors = listOf(
        Vector(
            name = "FEL (full enhancement layer)",
            source = hex(
            "1908090840613650ae20002008020080200802007f801ffc00ffc001fffa0000030100000300d0000008000006800000400000340000030200000301" +
            "a000001000000d0000030080000068000004000003034000002000000a86d9e67b2f863efc189e6029e98c06b8c566a7cd5f8dffcb6d8c39e38a9981" +
            "b86ca6790f405f434cb7d80e9e04c349fd3bb77ec2cd5de3a147d44c0a2e8062164a029b5d59500ed38f58c46c4ec13a14582cff3023536d57bbb6e4" +
            "11483b92966413698fce6bc31bd620fadd405bbef4643160b1f01bf2eefbf2a5e2f3ccb4abf3cc3983779e7568311b00480000400400400000401200" +
            "0010010010000010048000040040040000072566000035ea2566f9fceb1c256644ca0000030100000300080000030008000003001c36224301860a5e" +
            "308e051400000301a63e5affff000003000003000003000060200f80e1518030080059ca1200c028218df82580080061400002022a51208805000003" +
            "0002281150120c07d000020d60015eb8f29d8280"
            ),
            expected81 = hex(
            "19080908406136506f003ff801ffc00fffd0000008000006800000400000340000030200000301c95980000d7a8959be7f3ac7095991328000004000" +
            "000302000003000200000300070d8890c06182978c23814500000300698f96bfffc000000300000300000300180803e038546030080059ca1200c028" +
            "218df82580080061400002022a512088050000030002281150120c07d000020d60015e6860e55280"
            ),
        ),
        Vector(
            name = "MEL (minimal enhancement layer)",
            source = hex(
            "1908090840613650af003ff801ffc00ffc001fffa000001000000d000003008000006800000400000300004000002000002000000300040000030200" +
            "0003020000030000400000200000200000344acc00006bd44acdf3f9d6384acc8994000003020000030010000003001000000300386c4486030c14bc" +
            "611c0a28000003034c7cb5fffe0000030000030000030000c0401f01c2a2003008004f930f010115f0ae448301f40000800000030000f91f77ee80"
            ),
            expected81 = hex(
            "19080908406136506f003ff801ffc00fffd0000008000006800000400000340000030200000301a2566000035ea2566f9fceb1c256644ca000001000" +
            "00030080000003008000000301c36224301860a5e308e0514000001a63e5affff000000300000300000300060200f80e15103008004f930f010115f0" +
            "ae448301f400008000000300008cf420d580"
            ),
        ),
        Vector(
            name = "MEL with L8 blocks",
            source = hex(
            "1908090840613650af003ff801ffc00ffc001fffa000001000000d000003008000006800000400000300004000002000002000000300040000030200" +
            "0003020000030000400000200000200000392b300001af512b37cfe758e12b3226500000080000030040000003004000000300e1b112180c3052f184" +
            "7028a000000d31f2d7fff8000003000003000003000301007c070a840030080060e40000c0282162d7ee5518007c140001805646ff9008fdb000ff28" +
            "000300b01e05a006146002001000080891c32c20140000030000030000030048301f400008000003000140301c0040031900e08017f480c7c38007c1" +
            "8008007db41200ff800080aaa02e0580"
            ),
            expected81 = hex(
            "19080908406136506f003ff801ffc00fffd0000008000006800000400000340000030200000301c95980000d7a8959be7f3ac7095991328000004000" +
            "000302000003000200000300070d8890c06182978c23814500000300698f96bfffc000000300000300000300180803e038542030080060e40000c028" +
            "2162d7ee5518007c140001805646ff9008fdb000ff28000300b01e05a006146002001000080891c32c20140000030000030000030048301f40000800" +
            "0003000140301c0040031900e08017f480c7c38007c18008007db41200ff80008060ac23b980"
            ),
        ),
        Vector(
            name = "FEL with data before the CRC",
            source = hex(
            "1908090840613650af003ff801ffc00ffc001fffa000001000000d000003008000006800000400000302009000008008008000008024000020020020" +
            "0000200900000800800800000e4acc00006bd44acdf3f9d6384acc8994000003020000030010000003001000000300386c4486030c14bc611c0a2800" +
            "0003034c7cb5fffe0000030000030000030000c0401f01c2a100300800410a6680c028217dd7e053b80080040001805647017000f470010008000300" +
            "b01e006001ffe002001000080800200020140000030000030000030048301f4000081450136900301c001f82cd0209027fc000408dd603a480"
            ),
            expected81 = hex(
            "19080908406136506f003ff801ffc00fffd0000008000006800000400000340000030200000301c95980000d7a8959be7f3ac7095991328000004000" +
            "000302000003000200000300070d8890c06182978c23814500000300698f96bfffc000000300000300000300180803e0385420300800410a6680c028" +
            "217dd7e053b80080040001805647017000f470010008000300b01e006001ffe002001000080800200020140000030000030000030048301f40000814" +
            "50136900301c001f82cd0209027fc00040f8b210fa80"
            ),
        ),
        Vector(
            name = "FEL with negative coefficients",
            source = hex(
            "1908090840613650ae20002008020080200802007f801ffc00ffc001fffa0000030100000300d0000008000006800000400000340000030200000301" +
            "a000001000000d0000030080000068000004000003034000002000000a975f994bd78710245747c064a84b02636346f74c2836ebbf403ee09e3e7188" +
            "905d698188e905b79752ca8cca27c619fdb9fd17cb179379fa70495d813793474297573018c80000053d261175c150172e426a79608153012b608919" +
            "44a2badf3ed63501d42f97d1034f67bf553485af9168efdc1934c720a8037adbc313ba5e7d000a7c62e9765d72ffbabcc00000401200001001001000" +
            "0010048000040040040000040120000100100100000301c95980000d7a8959be7f3ac7095991328000004000000302000003000200000300070d8890" +
            "c06182978c23814500000300698f96bfffc00000030000030000030018081f738054503008005bea2000c0282183b800800800800100020200180189" +
            "060fa000320000030000b39112a880"
            ),
            expected81 = hex(
            "19080908406136506f003ff801ffc00fffd0000008000006800000400000340000030200000301c95980000d7a8959be7f3ac7095991328000004000" +
            "000302000003000200000300070d8890c06182978c23814500000300698f96bfffc00000030000030000030018081f738054503008005bea2000c028" +
            "2183b800800800800100020200180189060fa000320000030000c678f57b80"
            ),
        ),
    )

    private val profile8 = hex(
            "19080908406136506f003ff801ffc00fffd0000008000006800000400000340000030200000301a2566000035ea2566f9fceb1c256644ca000001000" +
            "00030080000003008000000301c36224301860a5e308e0514000001a63e5affff000000300000300000300060207dce0151830080169b99980c02821" +
            "8008008005b6854100020200000300080500000300000300000300120c1f4000640000030000d2d3f72280"
    )

    private val profile5 = hex(
            "190809004061b6506f003ff801ffc00fffd000001000001b00000302000003036000004000006880000c7c1a448003f16c110c8000042fa95c000003" +
            "0000200000030020000003010ae7fa8ffa8ffa8d0ae7fa8ffa8ffa8d0ae7fffc00000300000300000300019081f738054630080169b99980c0282180" +
            "08008005b6854100020200000300080500000300000300000300120c1f40006400000300007b68c48480"
    )

    @Test
    fun rpuVectorsMatchDoviToolMode2() {
        for (vector in vectors) {
            val nal = nal(vector.source)
            val result = DvRpu81.convertRpuNal(nal, 0, nal.size)
            val converted = assertIs<DvRpu81.RpuResult.Converted>(result, vector.name)
            assertTrue(
                converted.nal.copyOfRange(2, converted.nal.size).contentEquals(vector.expected81),
                vector.name,
            )
            // O resultado ja e camada unica: nao converte de novo.
            val again = DvRpu81.convertRpuNal(converted.nal, 0, converted.nal.size)
            assertIs<DvRpu81.RpuResult.AlreadySingleLayer>(again, vector.name)
        }
    }

    @Test
    fun singleLayerAndProfile5AreNotConverted() {
        val p8 = nal(profile8)
        assertIs<DvRpu81.RpuResult.AlreadySingleLayer>(
            DvRpu81.convertRpuNal(p8, 0, p8.size),
        )
        val p5 = nal(profile5)
        assertIs<DvRpu81.RpuResult.Unconvertible>(
            DvRpu81.convertRpuNal(p5, 0, p5.size),
        )
    }

    @Test
    fun brokenCrcIsUnconvertible() {
        val broken = nal(vectors[0].source)
        broken[40] = (broken[40].toInt() xor 0x10).toByte()
        assertIs<DvRpu81.RpuResult.Unconvertible>(
            DvRpu81.convertRpuNal(broken, 0, broken.size),
        )
    }

    @Test
    fun sampleDropsEnhancementLayerAndConvertsRpu() {
        val rpu = vectors[0].source
        val parts = listOf(
            byteArrayOf(0, 0, 0, 1, 0x40, 1, 0x0C, 0x11),
            byteArrayOf(0, 0, 1, 0x26, 1, 0xAF.toByte(), 0, 0, 3, 1, 5, 6, 7),
            byteArrayOf(0, 0, 0, 1, 0x7E, 1, 0x40, 1, 9, 9, 9),
            byteArrayOf(0, 0, 1, 0x7E, 1, 0x42, 1, 8),
            byteArrayOf(0, 0, 0, 1, 0x7C, 1),
            rpu,
        )
        val sample = parts.fold(ByteArray(0)) { acc, part -> acc + part }
        val result = assertIs<DvRpu81.SampleResult.Converted>(DvRpu81.rewriteSample(sample))
        val head = byteArrayOf(
            0, 0, 0, 1, 0x40, 1, 0x0C, 0x11,
            0, 0, 0, 1, 0x26, 1, 0xAF.toByte(), 0, 0, 3, 1, 5, 6, 7,
            0, 0, 0, 1, 0x7C, 1,
        )
        assertTrue(result.bytes.copyOf(head.size).contentEquals(head))
        assertTrue(
            result.bytes.copyOfRange(head.size, result.bytes.size)
                .contentEquals(vectors[0].expected81),
        )
        assertEquals(1, result.convertedRpus)
        assertEquals(2, result.droppedEnhancementLayers)
    }

    @Test
    fun plainAndLengthPrefixedSamples() {
        val plain = byteArrayOf(0, 0, 0, 1, 0x26, 1, 1, 2, 3)
        assertIs<DvRpu81.SampleResult.Passthrough>(DvRpu81.rewriteSample(plain))
        val lengthPrefixed = byteArrayOf(0, 0, 0, 9, 0x26, 1, 1, 2, 3, 4)
        assertIs<DvRpu81.SampleResult.Unconvertible>(DvRpu81.rewriteSample(lengthPrefixed))
    }

    @Test
    fun codecsRewriteKeepsLevel() {
        assertEquals("dvhe.08.06", dv7CodecsTo81("dvhe.07.06"))
        assertEquals("dvh1.08.09", dv7CodecsTo81("dvh1.07.09"))
        assertEquals("dvhe.08.06", dv7CodecsTo81(" DVHE.07.06 "))
        assertNull(dv7CodecsTo81("dvhe.08.06"))
        assertNull(dv7CodecsTo81("dvhe.05.06"))
        assertNull(dv7CodecsTo81("hvc1.2.4.L153"))
        assertNull(dv7CodecsTo81(null))
        assertEquals(6, dvLevelId("dvhe.07.06"))
        assertEquals(9, dvLevelId("dvh1.08.09"))
        assertNull(dvLevelId("hvc1.2.4.L153"))
        assertNull(dvLevelId(null))
    }

    private fun nal(rpu: ByteArray): ByteArray =
        byteArrayOf(0x7C, 0x01) + rpu

    private fun hex(value: String): ByteArray {
        val clean = value.replace(" ", "")
        return ByteArray(clean.length / 2) { index ->
            clean.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }
}
