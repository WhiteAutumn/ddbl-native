package dev.autumn.ddblnative

import kotlin.concurrent.thread
import kotlin.system.exitProcess

fun main(args: Array<String>) {
	thread(isDaemon = true) {
		readlnOrNull()
		// A normal JVM exit lets the tracing agent write its final snapshot on Windows.
		exitProcess(0)
	}

	val main = Class.forName(args.first()).getMethod("main", Array<String>::class.java)
	main.invoke(null, args.copyOfRange(1, args.size))
}
