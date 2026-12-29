package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.SpaceBar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class FidelFamily(
    val orders: List<String>
)

/**
 * 34 standard Amharic Fidel families with 7 vowel orders (+ common 8th labialized forms).
 */
private val AMHARIC_FAMILIES: List<FidelFamily> = listOf(
    FidelFamily(listOf("ሀ", "ሁ", "ሂ", "ሃ", "ሄ", "ህ", "ሆ")),
    FidelFamily(listOf("ለ", "ሉ", "ሊ", "ላ", "ሌ", "ል", "ሎ", "ሏ")),
    FidelFamily(listOf("ሐ", "ሑ", "ሒ", "ሓ", "ሔ", "ሕ", "ሖ", "ሗ")),
    FidelFamily(listOf("መ", "ሙ", "ሚ", "ማ", "ሜ", "ም", "ሞ", "ሟ")),
    FidelFamily(listOf("ሠ", "ሡ", "ሢ", "ሣ", "ሤ", "ሥ", "ሦ", "ሧ")),
    FidelFamily(listOf("ረ", "ሩ", "ሪ", "ራ", "ሬ", "ር", "ሮ", "ሯ")),
    FidelFamily(listOf("ሰ", "ሱ", "ሲ", "ሳ", "ሴ", "ስ", "ሶ", "ሷ")),
    FidelFamily(listOf("ሸ", "ሹ", "ሺ", "ሻ", "ሼ", "ሽ", "ሾ", "ሿ")),
    FidelFamily(listOf("ቀ", "ቁ", "ቂ", "ቃ", "ቄ", "ቅ", "ቆ", "ቋ")),
    FidelFamily(listOf("በ", "ቡ", "ቢ", "ባ", "ቤ", "ብ", "ቦ", "ቧ")),
    FidelFamily(listOf("ቨ", "ቩ", "ቪ", "ቫ", "ቬ", "ቭ", "ቮ", "ቯ")),
    FidelFamily(listOf("ተ", "ቱ", "ቲ", "ታ", "ቴ", "ት", "ቶ", "ቷ")),
    FidelFamily(listOf("ቸ", "ቹ", "ቺ", "ቻ", "ቼ", "ች", "ቾ", "ቿ")),
    FidelFamily(listOf("ኀ", "ኁ", "ኂ", "ኃ", "ኄ", "ኅ", "ኆ", "ኋ")),
    FidelFamily(listOf("ነ", "ኑ", "ኒ", "ና", "ኔ", "ን", "ኖ", "ኗ")),
    FidelFamily(listOf("ኘ", "ኙ", "ኚ", "ኛ", "ኜ", "ኝ", "ኞ", "ኟ")),
    FidelFamily(listOf("አ", "ኡ", "ኢ", "ኣ", "ኤ", "እ", "ኦ", "ኧ")),
    FidelFamily(listOf("ከ", "ኩ", "ኪ", "ካ", "ኬ", "ክ", "ኮ", "ኳ")),
    FidelFamily(listOf("ኸ", "ኹ", "ኺ", "ኻ", "ኼ", "ኽ", "ኾ")),
    FidelFamily(listOf("ወ", "ዉ", "ዊ", "ዋ", "ዌ", "ው", "ዎ")),
    FidelFamily(listOf("ዐ", "ዑ", "ዒ", "ዓ", "ዔ", "ዕ", "ዖ")),
    FidelFamily(listOf("ዘ", "ዙ", "ዚ", "ዛ", "ዜ", "ዝ", "ዞ", "ዟ")),
    FidelFamily(listOf("ዠ", "ዡ", "ዢ", "ዣ", "ዤ", "ዥ", "ዦ", "ዧ")),
    FidelFamily(listOf("የ", "ዩ", "ዪ", "ያ", "ዬ", "ይ", "ዮ")),
    FidelFamily(listOf("ደ", "ዱ", "ዲ", "ዳ", "ዴ", "ድ", "ዶ", "ዷ")),
    FidelFamily(listOf("ጀ", "ጁ", "ጂ", "ጃ", "ጄ", "ጅ", "ጆ", "ጇ")),
    FidelFamily(listOf("ገ", "ጉ", "ጊ", "ጋ", "ጌ", "ግ", "ጎ", "ጓ")),
    FidelFamily(listOf("ጠ", "ጡ", "ጢ", "ጣ", "ጤ", "ጥ", "ጦ", "ጧ")),
    FidelFamily(listOf("ጨ", "ጩ", "ጪ", "ጫ", "ጬ", "ጭ", "ጮ", "ጯ")),
    FidelFamily(listOf("ጰ", "ጱ", "ጲ", "ጳ", "ጴ", "ጵ", "ጶ", "ጷ")),
    FidelFamily(listOf("ጸ", "ጹ", "ጺ", "ጻ", "ጼ", "ጽ", "ጾ", "ጿ")),
    FidelFamily(listOf("ፀ", "ፁ", "ፂ", "ፃ", "ፄ", "ፅ", "ፆ")),
    FidelFamily(listOf("ፈ", "ፉ", "ፊ", "ፋ", "ፌ", "ፍ", "ፎ", "ፏ")),
    FidelFamily(listOf("ፐ", "ፑ", "ፒ", "ፓ", "ፔ", "ፕ", "ፖ", "ፗ"))
)

private val ETHIOPIC_SYMBOLS_AND_NUMS = listOf(
    "።", "፣", "፤", "፥", "?", "!",
    "፩", "፪", "፫", "፬", "፭", "፮",
    "፯", "፰", "፱", "፲", "፳", "፴",
    "1", "2", "3", "4", "5", "6",
    "7", "8", "9", "0", "«", "»"
)

/**
 * Built-in Amharic Fidel (Geez) keyboard so users can type native Amharic script
 * anywhere in Qelem, even on emulators/devices without an Amharic system IME installed.
 */
@Composable
fun AmharicFidelKeyboard(
    visible: Boolean,
    text: String,
    onTextChange: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var activeFamilyIndex by remember { mutableIntStateOf(0) }
    var showSymbols by remember { mutableStateOf(false) }

    AnimatedVisibility(visible = visible, modifier = modifier) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("amharic_fidel_keyboard"),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.96f),
            tonalElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Top Vowel-Order Ribbon for the active Fidel family
                val activeFamily = AMHARIC_FAMILIES[activeFamilyIndex]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "ፊደል",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    LazyRow(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("amharic_vowel_ribbon"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp)
                    ) {
                        items(activeFamily.orders) { orderChar ->
                            val isLastMatching = text.isNotEmpty() && text.last().toString() == orderChar
                            Surface(
                                onClick = {
                                    val updated = if (
                                        text.isNotEmpty() &&
                                        activeFamily.orders.any { it == text.last().toString() }
                                    ) {
                                        text.dropLast(1) + orderChar
                                    } else {
                                        text + orderChar
                                    }
                                    onTextChange(updated)
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isLastMatching) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                },
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                                ),
                                modifier = Modifier
                                    .size(width = 44.dp, height = 44.dp)
                                    .testTag("amharic_order_$orderChar")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = orderChar,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isLastMatching) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Surface(
                        onClick = onClose,
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("amharic_keyboard_close")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "ዝጋ",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = "ዝጋ",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }

                // Base Fidel Grid or Ethiopic Numerals & Punctuation
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 520.dp) 9 else 6
                    if (!showSymbols) {
                        val allKeys: List<Pair<String, Int?>> = remember {
                            AMHARIC_FAMILIES.mapIndexed { idx, family ->
                                family.orders.first() to idx
                            } + listOf("።" to null, "፣" to null)
                        }
                        val rows = remember(columns) { allKeys.chunked(columns) }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            rows.forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    rowItems.forEach { (charText, familyIdx) ->
                                        val isActive = familyIdx == activeFamilyIndex
                                        Surface(
                                            onClick = {
                                                if (familyIdx != null) {
                                                    activeFamilyIndex = familyIdx
                                                }
                                                onTextChange(text + charText)
                                            },
                                            shape = RoundedCornerShape(9.dp),
                                            color = if (isActive) {
                                                MaterialTheme.colorScheme.secondaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            border = if (isActive) {
                                                BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                            } else {
                                                null
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(40.dp)
                                                .testTag("amharic_key_$charText")
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = charText,
                                                    fontSize = 17.sp,
                                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    textAlign = TextAlign.Center
                                                )
                                            }
                                        }
                                    }
                                    repeat(columns - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        val symbolRows = remember(columns) { ETHIOPIC_SYMBOLS_AND_NUMS.chunked(columns) }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            symbolRows.forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    rowItems.forEach { symbol ->
                                        Surface(
                                            onClick = { onTextChange(text + symbol) },
                                            shape = RoundedCornerShape(9.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(42.dp)
                                                .testTag("amharic_symbol_$symbol")
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = symbol,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                    repeat(columns - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom Utility Row: ፩፪፫ toggle, ?, Space, Backspace
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = { showSymbols = !showSymbols },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .height(44.dp)
                            .width(68.dp)
                            .testTag("amharic_keyboard_symbols_toggle")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (showSymbols) "ሀለሐ" else "፩፪?",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Surface(
                        onClick = { onTextChange("$text ") },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .testTag("amharic_keyboard_space")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SpaceBar,
                                contentDescription = "ክፍተት",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "ክፍተት • Space",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Surface(
                        onClick = {
                            if (text.isNotEmpty()) {
                                onTextChange(text.dropLast(1))
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                        modifier = Modifier
                            .height(44.dp)
                            .width(64.dp)
                            .testTag("amharic_keyboard_backspace")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Backspace,
                                contentDescription = "አጥፋ",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }
    }
}
