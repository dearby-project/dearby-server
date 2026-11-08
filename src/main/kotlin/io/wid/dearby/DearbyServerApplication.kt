package io.wid.dearby

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class DearbyServerApplication

fun main(args: Array<String>) {
    runApplication<DearbyServerApplication>(*args)
}
