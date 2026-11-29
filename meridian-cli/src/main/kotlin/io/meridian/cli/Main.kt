package io.meridian.cli

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val out = java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), false, "UTF-8")
    val err = java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.err), false, "UTF-8")
    val code = Cli.run(args.toList(), out, err)
    out.flush()
    err.flush()
    exitProcess(code)
}
