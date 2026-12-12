package io.meridian.cli

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    // Keep SLF4J's provider-discovery warnings out of CLI error output.
    val diagnostics = "slf4j.internal.verbosity"
    if (System.getProperty(diagnostics) == null) System.setProperty(diagnostics, "ERROR")
    val out = java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), false, "UTF-8")
    val err = java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.err), false, "UTF-8")
    val code = Cli.run(args.toList(), out, err)
    out.flush()
    err.flush()
    exitProcess(code)
}
