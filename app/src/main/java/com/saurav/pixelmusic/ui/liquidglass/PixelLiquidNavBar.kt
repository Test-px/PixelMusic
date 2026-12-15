package com.saurav.pixelmusic.ui.liquidglass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import com.saurav.pixelmusic.ui.liquidglass.backdrop.catalog.utils.InteractiveHighlight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.saurav.pixelmusic.BottomNavItem
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.presentation.navigation.Screen
import com.saurav.pixelmusic.presentation.navigation.navigateToTopLevelSafely
import com.saurav.pixelmusic.ui.liquidglass.floatingtabbar.FloatingTabBarDefaults
import com.saurav.pixelmusic.ui.liquidglass.floatingtabbar.FloatingTabBarScrollConnection
import com.saurav.pixelmusic.ui.liquidglass.floatingtabbar.FoldingTabBar
import com.saurav.pixelmusic.ui.liquidglass.floatingtabbar.FoldingTabCell
import com.saurav.pixelmusic.ui.liquidglass.floatingtabbar.FoldingTabGroup
import com.saurav.pixelmusic.ui.liquidglass.shapes.NavContinuousCapsule
import com.saurav.pixelmusic.ui.liquidglass.tokens.GlassTintTokens
import kotlinx.collections.immutable.ImmutableList

// PixelMusic floating Liquid Glass navigation bar dimensions & shape
private val NavBarShape = NavContinuousCapsule
internal val LiquidNavBarRowHeight = 68.dp

/**
 * PixelMusic floating Liquid Glass navigation bar chrome (FoldingTabBar + FoldingTabGroup
 * with refractive draggable glass puck, NavContinuousCapsule, 68dp row height).
 */
@Composable
fun PixelLiquidNavBar(
    navController: NavHostController,
    navItems: ImmutableList<BottomNavItem>,
    currentRoute: String?,
    scrollConnection: FloatingTabBarScrollConnection,
    isMiniPlayerAvailable: Boolean = true,
    onSearchIconDoubleTap: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val latestCurrentRoute by rememberUpdatedState(currentRoute)
    val latestNavigationEnabled by rememberUpdatedState(currentRoute != null)
    val haptic = LocalHapticFeedback.current

    val glassConfig = LocalGlassEffectConfig.current
    val useGlass = glassConfig.isEnabledFor(GlassComponent.NAV_BAR) && isGlassAllowed()
    val appBackdrop = LocalAppBackdrop.current
    val backdropFrozen = LocalAppBackdropFrozen.current

    val isDark = MaterialTheme.colorScheme.surface.luminance() <= 0.5f
    val backgroundColor = if (useGlass) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow

    val selectedIconColor = MaterialTheme.colorScheme.primary
    val selectedLabelColor = selectedIconColor
    val unselectedIconColor = GlassTintTokens.glassContentColor(
        isDark = isDark,
        isSelected = false,
        isUnselectedTabLabel = false,
    )
    val unselectedLabelColor = GlassTintTokens.glassContentColor(
        isDark = isDark,
        isSelected = false,
        isUnselectedTabLabel = true,
    )

    val ambientColor = Color.Unspecified
    val targetRimColor = GlassTintTokens.pluckColor(isDark, ambientColor, glassConfig.highlightColor)
    val rimTintColor by animateColorAsState(
        targetValue = targetRimColor,
        animationSpec = tween(300, easing = FastOutSlowInEasing),
        label = "liquidNavBarRimTint",
    )
    val navHighlightAlpha = GlassTintTokens.pluckOpacity(
        isDark,
        ambientColor.isSpecified && !ambientColor.isHueless(),
    )

    val tabBarContentModifier = if (useGlass) {
        Modifier.liquidGlass(
            config = glassConfig,
            shape = NavBarShape,
            highlightAlpha = navHighlightAlpha,
            frozen = backdropFrozen,
            rimTintColor = rimTintColor,
            outerShadow = false,
        )
    } else {
        Modifier
    }

    // Place Search as the last entry in FoldingTabBar so it detaches cleanly on fold.
    // Online commonNavItems omits Search (default nav bar detaches it), so synthesize it here
    // to match default mode and prevent the last regular tab (Library) from duplicating on fold.
    val orderedItems = remember(navItems) {
        val searchItem = navItems.firstOrNull { it.screen.route == Screen.Search.route }
            ?: BottomNavItem(
                label = "Search",
                iconResId = R.drawable.rounded_search_24,
                selectedIconResId = R.drawable.rounded_search_24,
                screen = Screen.Search
            )
        val nonSearch = navItems.filter { it.screen.route != Screen.Search.route }
        nonSearch + searchItem
    }

    var stickyRoute by remember { mutableStateOf(orderedItems.firstOrNull()?.screen?.route ?: Screen.Home.route) }
    if (currentRoute != null && orderedItems.any { it.screen.route == currentRoute }) {
        stickyRoute = currentRoute
    }
    val selectedTabKey = stickyRoute

    CompositionLocalProvider(
        LocalSampledChromeDark provides null,
        LocalAccentColor provides selectedIconColor,
    ) {
        // On Search screen, collapse the Liquid Glass nav bar to only the Home button when the mini player is active.
        if (currentRoute == Screen.Search.route && isMiniPlayerAvailable) {
            val homeItem = orderedItems.firstOrNull { it.screen.route == Screen.Home.route }
                ?: orderedItems.firstOrNull()
            val glowScope = rememberCoroutineScope()
            val homeGlow = remember(glowScope) { InteractiveHighlight(animationScope = glowScope) }
            val noTap = remember { MutableInteractionSource() }
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
                contentAlignment = Alignment.BottomStart,
            ) {
                Box(
                    modifier = Modifier
                        .size(LiquidNavBarRowHeight)
                        .graphicsLayer(elasticStretchLayerBlock(homeGlow))
                        .background(backgroundColor, NavBarShape)
                        .clip(NavBarShape)
                        .then(tabBarContentModifier)
                        .then(homeGlow.gestureModifier)
                        .then(homeGlow.modifier)
                        .clickable(noTap, null) {
                            if (!latestNavigationEnabled) return@clickable
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            navController.navigateToTopLevelSafely(Screen.Home.route)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = homeItem?.selectedIconResId ?: homeItem?.iconResId ?: R.drawable.rounded_home_24),
                        contentDescription = homeItem?.label ?: "Home",
                        tint = selectedIconColor,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            return@CompositionLocalProvider
        }

        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            FoldingTabBar(
                selectedTabKey = selectedTabKey,
                scrollConnection = scrollConnection,
                rowHeight = LiquidNavBarRowHeight,
                tabBarContentModifier = tabBarContentModifier,
                colors = FloatingTabBarDefaults.colors(
                    backgroundColor = backgroundColor,
                    accessoryBackgroundColor = backgroundColor,
                ),
                shapes = FloatingTabBarDefaults.shapes(
                    tabBarShape = NavBarShape,
                    accessoryShape = NavBarShape,
                ),
                sizes = FloatingTabBarDefaults.sizes(),
                elevations = FloatingTabBarDefaults.elevations(),
                detachSearchWhenExpanded = true,
                modifier = Modifier.fillMaxWidth(),
                expandedTabs = { tabs, surfaceBackdrop ->
                    val selectedIndex = tabs.indexOfFirst { it.key == selectedTabKey }.coerceAtLeast(0)
                    val selectedIndexState = rememberUpdatedState(selectedIndex)
                    FoldingTabGroup(
                        selectedTabIndex = { selectedIndexState.value },
                        onTabSelected = { index -> tabs.getOrNull(index)?.onClick?.invoke() },
                        backdrop = if (useGlass) appBackdrop else surfaceBackdrop,
                        surfaceBackdrop = surfaceBackdrop,
                        tabsCount = tabs.size,
                        accentColor = selectedIconColor,
                        containerColor = Color.Transparent,
                        height = LiquidNavBarRowHeight,
                        indicatorVisible = tabs.any { it.key == selectedTabKey },
                    ) {
                        tabs.forEach { tab ->
                            FoldingTabCell(onClick = tab.onClick, onLongClick = tab.onLongClick) {
                                tab.icon()
                                tab.title()
                            }
                        }
                    }
                },
            ) {
                orderedItems.forEach { item ->
                    val route = item.screen.route
                    val isSelected = route == selectedTabKey
                    val iconSize = if (route == Screen.Explore.route || route == Screen.Search.route) 24.dp else 26.dp
                    val iconRes = if (isSelected && item.selectedIconResId != null && item.selectedIconResId != 0) {
                        item.selectedIconResId
                    } else {
                        item.iconResId
                    }
                    tab(
                        key = route,
                        title = {
                            Text(
                                text = item.label,
                                color = if (isSelected) selectedLabelColor else unselectedLabelColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 10.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            )
                        },
                        icon = {
                            Box(
                                modifier = Modifier.size(if (route == Screen.Explore.route || route == Screen.Search.route) 28.dp else 32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(id = iconRes),
                                    contentDescription = item.label,
                                    tint = if (isSelected) selectedIconColor else unselectedIconColor,
                                    modifier = Modifier.size(iconSize),
                                )
                            }
                        },
                        onClick = {
                            if (!latestNavigationEnabled) return@tab
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (latestCurrentRoute != route) {
                                navController.navigateToTopLevelSafely(route)
                            } else if (route == Screen.Search.route) {
                                onSearchIconDoubleTap()
                            }
                        },
                    )
                }
            }
        }
    }
}
