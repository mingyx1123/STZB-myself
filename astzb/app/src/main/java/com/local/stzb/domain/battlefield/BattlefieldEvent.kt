package com.local.stzb.domain.battlefield

enum class EventCategory { URGENT, BATTLE, MARCH, SIEGE, SYSTEM }

enum class EventPriority { NORMAL, IMPORTANT, CRITICAL }

sealed interface EventTarget {
    data class Battle(val battleId: Int) : EventTarget
    data class Team(val teamId: Int) : EventTarget
    data class Cell(val wid: Int) : EventTarget
    data object Diagnostics : EventTarget
    data object None : EventTarget
}

data class BattlefieldEvent(
    val id: String,
    val occurredAt: Long,
    val category: EventCategory,
    val priority: EventPriority,
    val title: String,
    val summary: String,
    val details: List<String> = emptyList(),
    val teamContext: BattlefieldTeamContext? = null,
    val teamPresentation: BattlefieldTeamPresentation? = null,
    val target: EventTarget = EventTarget.None,
) {
    val isUrgent: Boolean
        get() = priority == EventPriority.CRITICAL || category == EventCategory.URGENT
}

data class BattlefieldTeamContext(
    val ownerUid: Int,
    val armyHeroType: String = "",
    val stateText: String = "",
    val destinationText: String = "",
    val arrivalAt: Long? = null,
    /** Cells per hour. From realMarch when present, otherwise derived from the route. */
    val speedCellsPerHour: Int = 0,
    /** Seconds per cell as reported by the game; 0 when the packet did not carry it. */
    val unitTimeCost: Int = 0,
    /** Game army state: 1=行军, 2=驻守, 5=驻扎, 25=调动, 0=removed. */
    val stateCode: Int = 0,
    /** Seconds this army has been stationed where it is; 0 while marching. */
    val resideSeconds: Long = 0,
    /** Coordinates the army holds or is heading to, used for viewport and 3x3 filtering. */
    val positionXy: String = "",
    val toWid: Int = 0,
    val currentWid: Int = 0,
)

data class BattlefieldTeamPresentation(
    val teamId: Int,
    val heroes: List<BattlefieldHero>,
    val routeText: String,
    val destinationText: String,
    val moraleText: String,
    val stateText: String,
    val recordText: String,
    val arrivalText: String,
    val arrivalAt: Long?,
    val winRate: Double?,
)

data class BattlefieldHero(
    val positionLabel: String,
    val heroId: Long,
    val iconId: Long,
    val name: String,
    val level: Int,
    val advance: Int,
    val skills: List<BattlefieldSkill>,
)

data class BattlefieldSkill(val name: String, val level: Int)
