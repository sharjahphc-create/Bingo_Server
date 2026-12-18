package com.example.domain.model

import kotlinx.serialization.Serializable

/**
 * Independently selectable TV / external display presentation modes.
 * Strictly controls visual presentation & logical subscriptions — never game state or number selection.
 */
@Serializable
enum class SelectiveDisplayMode(val label: String, val shortLabel: String, val description: String) {
    BINGO_SHOWTIME(
        label = "Bingo Showtime",
        shortLabel = "Showtime",
        description = "Fullscreen animated glass roulette globe and official ball reveal."
    ),
    BINGO_LIVE(
        label = "Bingo Live",
        shortLabel = "Bingo Live",
        description = "Fullscreen 2x1 stage: Showtime globe, Current call + recent calls, and 3x2 player tracker."
    ),
    BINGO_NUMBER_BOARD(
        label = "Bingo Number Board",
        shortLabel = "Board",
        description = "High-visibility complete 75/90-ball master board with recent calls."
    ),
    NUMBERS_NEEDED_TO_WIN(
        label = "Numbers Needed to Win",
        shortLabel = "Tracker",
        description = "Live card-by-card race sorted by missing numbers and 1-away alerts."
    ),
    WINNER_DISPLAY(
        label = "Winner Display",
        shortLabel = "Winners",
        description = "Dedicated server-validated winner showcase with celebration confetti."
    ),
    RECENT_NUMBERS(
        label = "Recent Numbers",
        shortLabel = "Recent",
        description = "Prominent current ball paired with ordered call history sequence."
    ),
    CURRENT_NUMBER_ONLY(
        label = "Current Number Only",
        shortLabel = "Current Ball",
        description = "Stage-sized official bingo ball with letter, number, and color coding."
    ),
    FULL_BINGO_SCREEN(
        label = "Full Bingo Screen",
        shortLabel = "Full Screen",
        description = "Complete broadcast view: Showtime roulette, reveal, tracker, and board."
    ),
    CUSTOM(
        label = "Custom Layout",
        shortLabel = "Custom",
        description = "Admin-designed modular grid combining selected display components."
    );

    companion object {
        fun fromStored(value: String?): SelectiveDisplayMode =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: FULL_BINGO_SCREEN
    }
}

@Serializable
enum class DisplayDeviceType(val label: String) {
    BROWSER_TV("Smart TV / Browser"),
    ANDROID_TV("Android TV"),
    LOCAL_MIRROR("Local TV Preview"),
    CAST_MIRROR("Wireless Screen Cast");

    companion object {
        fun fromStored(value: String?): DisplayDeviceType =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: BROWSER_TV
    }
}

@Serializable
enum class DisplayConnectionType(val label: String) {
    LOCAL_URL("Local Wi-Fi URL"),
    WEBSOCKET("WebSocket Live"),
    CAST_MIRROR("Screen Mirror");

    companion object {
        fun fromStored(value: String?): DisplayConnectionType =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: WEBSOCKET
    }
}

@Serializable
enum class DisplayComponentType(val label: String) {
    SHOWTIME_GLOBE("Glass Roulette Globe"),
    CURRENT_NUMBER("Current Official Number"),
    NUMBER_BOARD("Master Number Board"),
    RECENT_CALLS("Recent Called Numbers"),
    NUMBERS_NEEDED_TO_WIN("Numbers Needed to Win"),
    WINNER_NOTIFICATIONS("Winner Announcements"),
    GAME_STATS("Game & Lobby Stats");

    companion object {
        fun fromStored(value: String?): DisplayComponentType? =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}

@Serializable
enum class DisplayLayoutType(val label: String) {
    GRID("Grid"),
    SPLIT("Split"),
    STACK("Stack");

    companion object {
        fun fromStored(value: String?): DisplayLayoutType =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: GRID
    }
}

@Serializable
enum class DisplayComponentSize(val label: String) {
    COMPACT("Compact"),
    STANDARD("Standard"),
    FEATURED("Featured");

    companion object {
        fun fromStored(value: String?): DisplayComponentSize =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: STANDARD
    }
}

@Serializable
enum class LayoutTemplateKey(val label: String, val subtitle: String) {
    ENTERTAINMENT("Entertainment", "Glass globe + Current number + Recent calls"),
    COMPETITIVE("Competitive", "Current number + Master board + Numbers needed to win"),
    WINNER_TRACKING("Winner Tracking", "Numbers needed to win + Winner announcements + Current number"),
    COMPLETE_EVENT("Complete Event", "Full multi-panel stage with globe, board, tracker & stats"),
    CUSTOM("Custom", "Choose exact components, sizes, and arrangement");

    companion object {
        fun fromStored(value: String?): LayoutTemplateKey =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: CUSTOM
    }
}

/**
 * Logical subscription categories so each display only subscribes to / receives updates
 * relevant to its active mode or custom components.
 */
enum class DisplaySubscriptionCategory {
    GAME_CORE,
    SHOWTIME_GLOBE,
    CURRENT_NUMBER,
    NUMBER_BOARD,
    RECENT_CALLS,
    TRACKER,
    WINNERS,
    STATS
}

@Serializable
data class DisplayComponentConfig(
    val componentType: DisplayComponentType,
    val enabled: Boolean = true,
    val size: DisplayComponentSize = DisplayComponentSize.STANDARD,
    val columnSpan: Int = 1,
    val order: Int = 0
) {
    fun normalized(index: Int = order): DisplayComponentConfig = copy(
        columnSpan = columnSpan.coerceIn(1, 2),
        order = index.coerceAtLeast(0)
    )
}

@Serializable
data class CustomLayoutConfig(
    val layoutType: DisplayLayoutType = DisplayLayoutType.GRID,
    val columns: Int = 2,
    val components: List<DisplayComponentConfig> = emptyList()
) {
    fun normalized(): CustomLayoutConfig {
        val safeColumns = when (layoutType) {
            DisplayLayoutType.STACK -> 1
            DisplayLayoutType.SPLIT -> 2
            DisplayLayoutType.GRID -> columns.coerceIn(1, 3)
        }
        val seen = HashSet<DisplayComponentType>()
        val deduped = components
            .filter { seen.add(it.componentType) }
            .sortedBy { it.order }
            .mapIndexed { idx, item -> item.normalized(idx) }
        val resolved = if (deduped.any { it.enabled }) {
            deduped
        } else {
            listOf(
                DisplayComponentConfig(
                    componentType = DisplayComponentType.CURRENT_NUMBER,
                    enabled = true,
                    size = DisplayComponentSize.FEATURED,
                    columnSpan = 1,
                    order = 0
                )
            )
        }
        return copy(columns = safeColumns, components = resolved)
    }

    fun enabledComponents(): List<DisplayComponentConfig> =
        components.filter { it.enabled }.sortedBy { it.order }
}

data class BuiltInLayoutSeed(
    val layoutId: String,
    val layoutName: String,
    val templateKey: LayoutTemplateKey,
    val layoutType: DisplayLayoutType,
    val config: CustomLayoutConfig
)

object BuiltInDisplayLayouts {
    const val LAYOUT_ENTERTAINMENT = "template_entertainment"
    const val LAYOUT_COMPETITIVE = "template_competitive"
    const val LAYOUT_WINNER_TRACKING = "template_winner_tracking"
    const val LAYOUT_COMPLETE_EVENT = "template_complete_event"

    val allTemplates: List<BuiltInLayoutSeed> = listOf(
        BuiltInLayoutSeed(
            layoutId = LAYOUT_ENTERTAINMENT,
            layoutName = "Entertainment",
            templateKey = LayoutTemplateKey.ENTERTAINMENT,
            layoutType = DisplayLayoutType.GRID,
            config = CustomLayoutConfig(
                layoutType = DisplayLayoutType.GRID,
                columns = 2,
                components = listOf(
                    DisplayComponentConfig(DisplayComponentType.SHOWTIME_GLOBE, true, DisplayComponentSize.FEATURED, 1, 0),
                    DisplayComponentConfig(DisplayComponentType.CURRENT_NUMBER, true, DisplayComponentSize.FEATURED, 1, 1),
                    DisplayComponentConfig(DisplayComponentType.RECENT_CALLS, true, DisplayComponentSize.STANDARD, 2, 2),
                    DisplayComponentConfig(DisplayComponentType.WINNER_NOTIFICATIONS, true, DisplayComponentSize.COMPACT, 2, 3)
                )
            )
        ),
        BuiltInLayoutSeed(
            layoutId = LAYOUT_COMPETITIVE,
            layoutName = "Competitive",
            templateKey = LayoutTemplateKey.COMPETITIVE,
            layoutType = DisplayLayoutType.GRID,
            config = CustomLayoutConfig(
                layoutType = DisplayLayoutType.GRID,
                columns = 2,
                components = listOf(
                    DisplayComponentConfig(DisplayComponentType.CURRENT_NUMBER, true, DisplayComponentSize.STANDARD, 1, 0),
                    DisplayComponentConfig(DisplayComponentType.NUMBERS_NEEDED_TO_WIN, true, DisplayComponentSize.FEATURED, 1, 1),
                    DisplayComponentConfig(DisplayComponentType.NUMBER_BOARD, true, DisplayComponentSize.FEATURED, 2, 2),
                    DisplayComponentConfig(DisplayComponentType.RECENT_CALLS, true, DisplayComponentSize.COMPACT, 2, 3)
                )
            )
        ),
        BuiltInLayoutSeed(
            layoutId = LAYOUT_WINNER_TRACKING,
            layoutName = "Winner Tracking",
            templateKey = LayoutTemplateKey.WINNER_TRACKING,
            layoutType = DisplayLayoutType.SPLIT,
            config = CustomLayoutConfig(
                layoutType = DisplayLayoutType.SPLIT,
                columns = 2,
                components = listOf(
                    DisplayComponentConfig(DisplayComponentType.NUMBERS_NEEDED_TO_WIN, true, DisplayComponentSize.FEATURED, 1, 0),
                    DisplayComponentConfig(DisplayComponentType.WINNER_NOTIFICATIONS, true, DisplayComponentSize.FEATURED, 1, 1),
                    DisplayComponentConfig(DisplayComponentType.CURRENT_NUMBER, true, DisplayComponentSize.STANDARD, 1, 2),
                    DisplayComponentConfig(DisplayComponentType.GAME_STATS, true, DisplayComponentSize.COMPACT, 1, 3)
                )
            )
        ),
        BuiltInLayoutSeed(
            layoutId = LAYOUT_COMPLETE_EVENT,
            layoutName = "Complete Event",
            templateKey = LayoutTemplateKey.COMPLETE_EVENT,
            layoutType = DisplayLayoutType.GRID,
            config = CustomLayoutConfig(
                layoutType = DisplayLayoutType.GRID,
                columns = 3,
                components = listOf(
                    DisplayComponentConfig(DisplayComponentType.SHOWTIME_GLOBE, true, DisplayComponentSize.FEATURED, 1, 0),
                    DisplayComponentConfig(DisplayComponentType.CURRENT_NUMBER, true, DisplayComponentSize.FEATURED, 1, 1),
                    DisplayComponentConfig(DisplayComponentType.NUMBERS_NEEDED_TO_WIN, true, DisplayComponentSize.STANDARD, 1, 2),
                    DisplayComponentConfig(DisplayComponentType.WINNER_NOTIFICATIONS, true, DisplayComponentSize.STANDARD, 1, 3),
                    DisplayComponentConfig(DisplayComponentType.RECENT_CALLS, true, DisplayComponentSize.STANDARD, 2, 4),
                    DisplayComponentConfig(DisplayComponentType.NUMBER_BOARD, true, DisplayComponentSize.FEATURED, 2, 5),
                    DisplayComponentConfig(DisplayComponentType.GAME_STATS, true, DisplayComponentSize.COMPACT, 2, 6)
                )
            )
        )
    )

    fun subscriptionsForDisplay(
        mode: SelectiveDisplayMode,
        customLayout: CustomLayoutConfig?
    ): Set<DisplaySubscriptionCategory> {
        val base = mutableSetOf(DisplaySubscriptionCategory.GAME_CORE)
        when (mode) {
            SelectiveDisplayMode.BINGO_SHOWTIME -> {
                base += DisplaySubscriptionCategory.SHOWTIME_GLOBE
                base += DisplaySubscriptionCategory.CURRENT_NUMBER
                base += DisplaySubscriptionCategory.WINNERS
            }
            SelectiveDisplayMode.BINGO_LIVE -> {
                base += DisplaySubscriptionCategory.SHOWTIME_GLOBE
                base += DisplaySubscriptionCategory.CURRENT_NUMBER
                base += DisplaySubscriptionCategory.RECENT_CALLS
                base += DisplaySubscriptionCategory.TRACKER
                base += DisplaySubscriptionCategory.WINNERS
            }
            SelectiveDisplayMode.BINGO_NUMBER_BOARD -> {
                base += DisplaySubscriptionCategory.CURRENT_NUMBER
                base += DisplaySubscriptionCategory.NUMBER_BOARD
                base += DisplaySubscriptionCategory.RECENT_CALLS
                base += DisplaySubscriptionCategory.STATS
            }
            SelectiveDisplayMode.NUMBERS_NEEDED_TO_WIN -> {
                base += DisplaySubscriptionCategory.CURRENT_NUMBER
                base += DisplaySubscriptionCategory.TRACKER
                base += DisplaySubscriptionCategory.WINNERS
            }
            SelectiveDisplayMode.WINNER_DISPLAY -> {
                base += DisplaySubscriptionCategory.CURRENT_NUMBER
                base += DisplaySubscriptionCategory.WINNERS
                base += DisplaySubscriptionCategory.STATS
            }
            SelectiveDisplayMode.RECENT_NUMBERS -> {
                base += DisplaySubscriptionCategory.CURRENT_NUMBER
                base += DisplaySubscriptionCategory.RECENT_CALLS
                base += DisplaySubscriptionCategory.STATS
            }
            SelectiveDisplayMode.CURRENT_NUMBER_ONLY -> {
                base += DisplaySubscriptionCategory.CURRENT_NUMBER
            }
            SelectiveDisplayMode.FULL_BINGO_SCREEN -> {
                base += DisplaySubscriptionCategory.entries
            }
            SelectiveDisplayMode.CUSTOM -> {
                val enabled = customLayout?.enabledComponents().orEmpty()
                if (enabled.isEmpty()) {
                    base += DisplaySubscriptionCategory.entries
                } else {
                    enabled.forEach { item ->
                        when (item.componentType) {
                            DisplayComponentType.SHOWTIME_GLOBE -> {
                                base += DisplaySubscriptionCategory.SHOWTIME_GLOBE
                                base += DisplaySubscriptionCategory.CURRENT_NUMBER
                            }
                            DisplayComponentType.CURRENT_NUMBER -> base += DisplaySubscriptionCategory.CURRENT_NUMBER
                            DisplayComponentType.NUMBER_BOARD -> base += DisplaySubscriptionCategory.NUMBER_BOARD
                            DisplayComponentType.RECENT_CALLS -> base += DisplaySubscriptionCategory.RECENT_CALLS
                            DisplayComponentType.NUMBERS_NEEDED_TO_WIN -> base += DisplaySubscriptionCategory.TRACKER
                            DisplayComponentType.WINNER_NOTIFICATIONS -> base += DisplaySubscriptionCategory.WINNERS
                            DisplayComponentType.GAME_STATS -> base += DisplaySubscriptionCategory.STATS
                        }
                    }
                }
            }
        }
        return base
    }
}
