// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

internal class PcmResampler(private val sourceRate: Int, private val outputRate: Int) {
    private var previous = 0
    private var phase = 0
    private var started = false

    fun capacity(inputSize: Int): Int = (inputSize.toLong() * outputRate / sourceRate).toInt() + 2

    fun convert(input: ShortArray, length: Int, output: ShortArray): Int {
        var written = 0
        for (index in 0 until length) {
            val sample = input[index].toInt()
            if (!started) {
                started = true
                output[written++] = input[index]
                phase = sourceRate
            } else {
                while (phase <= outputRate) {
                    output[written++] = (previous + (sample - previous).toLong() * phase / outputRate).toShort()
                    phase += sourceRate
                }
                phase -= outputRate
            }
            previous = sample
        }
        return written
    }
}
