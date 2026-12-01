package ua.kpi.comsys.polyglot.kotlin

import ua.kpi.comsys.polyglot.java.JavaRateRepository

fun JavaRateRepository.formattedHeader(): String = "[PROVIDER: ${JavaRateRepository.MODULE_CODE}]"
