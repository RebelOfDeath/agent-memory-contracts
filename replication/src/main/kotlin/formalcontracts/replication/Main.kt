package formalcontracts.replication

import formalcontracts.certificate.CertificateStatus
import formalcontracts.checker.FormalConformanceChecker
import formalcontracts.contract.FormalContract
import formalcontracts.export.PrismModelExporter
import java.io.File

/**
 * Checks one contract, writes its certificate, and exports a PRISM model and property file
 * unless the certificate is rejected.
 */
private fun emit(outDir: File, name: String, contract: FormalContract) {
    val certificate = FormalConformanceChecker().check(contract)
    File(outDir, "$name.certificate.txt").writeText(certificate.summary() + "\n")
    println("== $name")
    println(certificate.summary())

    if (certificate.status == CertificateStatus.Rejected) {
        println("(no model exported for a rejected contract)")
        return
    }
    val exporter = PrismModelExporter()
    File(outDir, "$name.prism").writeText(exporter.exportModel(contract, certificate))
    File(outDir, "$name.props").writeText(exporter.exportProperties(contract))
}

/**
 * Regenerates the certificates and PRISM inputs of the booking case study.
 * The first argument is the output directory (default: `out`).
 */
public fun main(args: Array<String>) {
    val outDir = File(args.firstOrNull() ?: "out").apply { mkdirs() }
    emit(outDir, "booking-skeleton", bookingSkeletonContract)
    emit(outDir, "booking-regular", bookingContract)
    emit(outDir, "booking-auto-retrieval", bookingWithRetrievalContract)
}
