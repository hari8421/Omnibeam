package dev.omnibeam

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.ConsumerIrManager
import android.hardware.usb.*
import android.os.SystemClock
import kotlin.math.roundToInt

class Transmitter(private val ctx: Context) {
    private val builtIn = ctx.getSystemService(ConsumerIrManager::class.java)
    private val usb = ctx.getSystemService(UsbManager::class.java)
    fun hasEmitter() = builtIn?.hasIrEmitter() == true
    fun send(wave: Wave) {
        if (hasEmitter()) {
            val ranges = builtIn.carrierFrequencies
            require(ranges == null || ranges.any { wave.hz in it.minFrequency..it.maxFrequency }) {
                "Emitter does not support ${wave.hz} Hz"
            }
            builtIn.transmit(wave.hz, wave.pulses)
            return
        }
        val device = usb.deviceList.values.firstOrNull { isIrToy(it) || it.vendorId == 0x0483 && it.productId == 0x5740 &&
            listOf(it.productName,it.manufacturerName).any { name -> name?.contains("Flipper",true) == true } }
            ?: error("Connect an Irdroid, USB IR Toy, or Flipper Zero over USB OTG or use a phone with an IR blaster")
        if (!usb.hasPermission(device)) {
            val intent = Intent("dev.omnibeam.USB").setPackage(ctx.packageName)
            usb.requestPermission(device, PendingIntent.getBroadcast(ctx,0,intent,PendingIntent.FLAG_IMMUTABLE))
            error("Allow USB access, then press the control again")
        }
        val interfaces = (0 until device.interfaceCount).map(device::getInterface)
        val control = interfaces.first { it.interfaceClass == UsbConstants.USB_CLASS_COMM }
        val data = interfaces.first { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA }
        val endpoints = (0 until data.endpointCount).map(data::getEndpoint)
        val out = endpoints.first { it.direction == UsbConstants.USB_DIR_OUT }
        val input = endpoints.first { it.direction == UsbConstants.USB_DIR_IN }
        if (isIrToy(device)) {
            sendIrToy(usb,device,data,out,input,wave)
            return
        }
        require(wave.pulses.size <= 1024) { "Signal exceeds USB adapter limit" }
        val cmd = "ir tx RAW F:${wave.hz} DC:33 ${wave.pulses.joinToString(" ")}\r".toByteArray()
        val conn = checkNotNull(usb.openDevice(device)) { "USB adapter unavailable" }
        try {
            check(conn.claimInterface(control,true) && conn.claimInterface(data,true)) { "USB adapter is busy" }
            check(conn.controlTransfer(0x21,0x22,1,control.id,null,0,1000) >= 0)
            fun prompt(): String {
                val response = StringBuilder()
                val bytes = ByteArray(4096)
                val deadline = SystemClock.elapsedRealtime() + 5000
                while (SystemClock.elapsedRealtime() < deadline && response.length < 100000) {
                    val count = conn.bulkTransfer(input,bytes,bytes.size,300)
                    if (count > 0) response.append(String(bytes,0,count))
                    if (response.endsWith(">: ")) return response.toString()
                }
                error("No Flipper CLI response. Close other USB apps and retry.")
            }
            conn.bulkTransfer(out,byteArrayOf(13),1,500)
            prompt()
            var offset = 0
            while (offset < cmd.size) {
                val count = conn.bulkTransfer(out,cmd,offset,minOf(64,cmd.size-offset),1000)
                check(count > 0) { "USB write failed" }
                offset += count
            }
            val reply = prompt()
            check(listOf("wrong arguments","busy","not found","too long").none { it in reply.lowercase() }) { "USB adapter rejected signal" }
        } finally {
            conn.controlTransfer(0x21,0x22,0,control.id,null,0,500)
            conn.close()
        }
    }
}

private fun isIrToy(d: UsbDevice) = d.vendorId == 0x04d8 && d.productId in listOf(0xfd08,0xf58b)

// USB IR Toy sampling mode, firmware v20+. Each big-endian word is a 21 µs interval.
private fun sendIrToy(usb: UsbManager, device: UsbDevice, data: UsbInterface,
                      out: UsbEndpoint, input: UsbEndpoint, wave: Wave) {
    val clocks = (3_000_000.0 / wave.hz).roundToInt()
    require(clocks in 1..256) { "Carrier is outside the USB emitter range" }
    val payload = java.nio.ByteBuffer.allocate(2 * (wave.pulses.size + 1)).apply {
        wave.pulses.forEach {
            val ticks = ((it + 10) / 21).coerceAtLeast(1)
            require(ticks < 65535) { "IR interval exceeds adapter range" }
            putShort(ticks.toShort())
        }
        putShort((-1).toShort())
    }.array()
    val conn = checkNotNull(usb.openDevice(device)) { "USB adapter unavailable" }
    try {
        check(conn.claimInterface(data,true)) { "USB adapter is busy" }
        fun write(bytes: ByteArray) {
            check(conn.bulkTransfer(out,bytes,bytes.size,1200) == bytes.size) { "USB write interrupted" }
        }
        fun read(): ByteArray {
            val buf = ByteArray(64)
            val n = conn.bulkTransfer(input,buf,buf.size,2500)
            check(n > 0) { "IR Toy response timed out" }
            return buf.copyOf(n)
        }
        write(byteArrayOf(-1,-1,0,0,0,0,0))
        Thread.sleep(5)
        write(byteArrayOf(118))
        val version = String(read(),Charsets.US_ASCII)
        require(version.matches(Regex("V[0-9]{3}")) && version.takeLast(2).toInt() >= 20) { "IR Toy firmware v20+ required" }
        write(byteArrayOf(115))
        check(String(read(),Charsets.US_ASCII).matches(Regex("S[0-9]{2}"))) { "Could not enter sampling mode" }
        write(byteArrayOf(6,(clocks-1).toByte(),0))
        write(byteArrayOf(0x26,0x24,0x25,3))
        var offset = 0
        while (offset < payload.size) {
            val space = read().single().toInt() and 255
            check(space in 1..64) { "Invalid IR Toy transmit window" }
            val end = minOf(offset + space,payload.size)
            write(payload.copyOfRange(offset,end))
            offset = end
        }
        var count = -1
        repeat(6) {
            val reply = read()
            if (reply.size == 3 && reply[0] == 't'.code.toByte()) {
                count = ((reply[1].toInt() and 255) shl 8) or (reply[2].toInt() and 255)
            }
            if (reply.contentEquals(byteArrayOf('C'.code.toByte()))) {
                check(count == payload.size) { "Incomplete IR transmission" }
                return
            }
        }
        error("IR Toy did not confirm transmission")
    } finally { conn.close() }
}
