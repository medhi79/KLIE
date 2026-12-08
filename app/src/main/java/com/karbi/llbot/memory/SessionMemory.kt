package com.karbi.llbot.memory

class SessionMemory {
    var activeScenario: String = "Free Chat"
    var lastSubject: String? = null
    var lastLocation: String? = null
    val turnHistory: MutableList<Pair<String, String>> = mutableListOf()

    fun recordTurn(userInput: String, karbiReply: String) {
        turnHistory.add(userInput to karbiReply)
    }

    fun resetScenario(scenario: String) {
        activeScenario = scenario
        lastSubject = null
        lastLocation = null
    }
}
