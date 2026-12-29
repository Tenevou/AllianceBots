package ru.alliancemc.alliancebots.bot;

public enum BotState {
    IDLE,
    CHASE,
    SPRINTING,
    W_TAP_RELEASE,
    W_TAP_RESUME,
    PLACE_SINGLE_BLOCK,
    TOWER_PREPARE,
    TOWER_JUMP,
    TOWER_PLACE,
    TOWER_LAND,
    TOWER_FINISH,
    BREAK_BLOCK,
    STUCK_ANALYSIS,
    SWING,
    ATTACK,
    KNOCKBACK,
    TARGET_LOST
}
