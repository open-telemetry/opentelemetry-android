/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package io.opentelemetry.instrumentation.compose.click

import android.os.SystemClock
import android.view.MotionEvent
import android.view.Window
import android.view.Window.Callback
import androidx.compose.runtime.collection.mutableVectorOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ModifierInfo
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.platform.AndroidComposeView
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsModifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockkClass
import io.opentelemetry.android.semconv.AppAttributes.APP_SCREEN_COORDINATE_X_KEY
import io.opentelemetry.android.semconv.AppAttributes.APP_SCREEN_COORDINATE_Y_KEY
import io.opentelemetry.android.semconv.AppAttributes.APP_WIDGET_ID_KEY
import io.opentelemetry.android.semconv.AppAttributes.APP_WIDGET_NAME_KEY
import io.opentelemetry.android.semconv.events.AppScreenClickEvent.Companion.APP_SCREEN_CLICK_EVENT_NAME
import io.opentelemetry.android.semconv.events.AppWidgetClickEvent.Companion.APP_WIDGET_CLICK_EVENT_NAME
import io.opentelemetry.kotlin.toOtelKotlinApi
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.equalTo
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class ComposeClickEventGeneratorTest {
    private lateinit var openTelemetryRule: OpenTelemetryRule

    private lateinit var composeClickEventGenerator: ComposeClickEventGenerator

    @MockK
    lateinit var composeLayoutNodeUtil: ComposeLayoutNodeUtil

    @MockK
    lateinit var window: Window

    @MockK
    lateinit var callback: Callback

    @MockK
    internal lateinit var composeView: AndroidComposeView

    @MockK
    lateinit var semanticsModifier: SemanticsModifier

    @MockK
    lateinit var modifier: Modifier

    @MockK
    lateinit var semanticsConfiguration: SemanticsConfiguration

    @Before
    fun setup() {
        openTelemetryRule = OpenTelemetryRule.create()
        MockKAnnotations.init(this, relaxUnitFun = true)
        composeClickEventGenerator =
            ComposeClickEventGenerator(
                openTelemetryRule.openTelemetry
                    .toOtelKotlinApi()
                    .loggerProvider
                    .getLogger("io.opentelemetry.android.instrumentation.compose"),
                composeLayoutNodeUtil,
            )

        every { window.callback } returns callback
        every { window.decorView } returns composeView
        every { window.callback = any() } returns Unit

        composeClickEventGenerator.startTracking(window)
    }

    @Test
    fun `capture click for a single hit target`() {
        val motionEvent =
            MotionEvent.obtain(0L, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 250f, 50f, 0)

        every { composeView.childCount } returns 0

        buildMockLayoutNodeTree(
            targetX = motionEvent.x,
            targetY = motionEvent.y,
            hitIndexes = listOf(2),
            clickableIndexes = listOf(2, 3, 4),
        )

        composeClickEventGenerator.generateClick(motionEvent)

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(APP_SCREEN_COORDINATE_X_KEY, motionEvent.x.toLong()),
                equalTo(APP_SCREEN_COORDINATE_Y_KEY, motionEvent.y.toLong()),
            )

        event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(APP_WIDGET_ID_KEY, "2"),
                equalTo(APP_WIDGET_NAME_KEY, "click"),
            )
    }

    @Test
    fun `capture click when there are two valid targets but the top target wins`() {
        val motionEvent =
            MotionEvent.obtain(0L, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 250f, 50f, 0)

        every { composeView.childCount } returns 0

        buildMockLayoutNodeTree(
            targetX = motionEvent.x,
            targetY = motionEvent.y,
            hitIndexes = listOf(3, 4),
            clickableIndexes = listOf(2, 3, 4),
        )

        composeClickEventGenerator.generateClick(motionEvent)

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(APP_SCREEN_COORDINATE_X_KEY, motionEvent.x.toLong()),
                equalTo(APP_SCREEN_COORDINATE_Y_KEY, motionEvent.y.toLong()),
            )

        event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(APP_WIDGET_ID_KEY, "3"),
                equalTo(APP_WIDGET_NAME_KEY, "click"),
            )
    }

    @Test
    fun `capture click uses testTag as widget name when feature flag enabled`() {
        val testTagGenerator =
            ComposeClickEventGenerator(
                openTelemetryRule.openTelemetry
                    .toOtelKotlinApi()
                    .loggerProvider
                    .getLogger("io.opentelemetry.android.instrumentation.compose"),
                composeLayoutNodeUtil,
                useTestTagAsWidgetName = true,
            )

        every { window.callback } returns callback
        every { window.decorView } returns composeView
        every { window.callback = any() } returns Unit
        testTagGenerator.startTracking(window)

        val motionEvent =
            MotionEvent.obtain(0L, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 250f, 50f, 0)

        every { composeView.childCount } returns 0
        every { semanticsConfiguration.getOrNull(eq(SemanticsProperties.TestTag)) } returns null

        buildMockLayoutNodeTreeWithTestTags(
            targetX = motionEvent.x,
            targetY = motionEvent.y,
            hitIndexes = listOf(2),
            clickableIndexes = listOf(2, 3, 4),
            testTagIndexes = mapOf(2 to "submit_button"),
        )

        testTagGenerator.generateClick(motionEvent)

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        val event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(APP_WIDGET_ID_KEY, "2"),
                equalTo(APP_WIDGET_NAME_KEY, "submit_button"),
            )
    }

    @Test
    fun `capture click falls back to semantics name when no testTag and feature flag enabled`() {
        val testTagGenerator =
            ComposeClickEventGenerator(
                openTelemetryRule.openTelemetry
                    .toOtelKotlinApi()
                    .loggerProvider
                    .getLogger("io.opentelemetry.android.instrumentation.compose"),
                composeLayoutNodeUtil,
                useTestTagAsWidgetName = true,
            )

        every { window.callback } returns callback
        every { window.decorView } returns composeView
        every { window.callback = any() } returns Unit
        testTagGenerator.startTracking(window)

        val motionEvent =
            MotionEvent.obtain(0L, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 250f, 50f, 0)

        every { composeView.childCount } returns 0
        every { semanticsConfiguration.getOrNull(eq(SemanticsProperties.TestTag)) } returns null

        buildMockLayoutNodeTree(
            targetX = motionEvent.x,
            targetY = motionEvent.y,
            hitIndexes = listOf(2),
            clickableIndexes = listOf(2, 3, 4),
        )

        testTagGenerator.generateClick(motionEvent)

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        val event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(APP_WIDGET_ID_KEY, "2"),
                equalTo(APP_WIDGET_NAME_KEY, "click"),
            )
    }

    @Test
    fun `capture click when there are two valid targets but the top target wins and use content description for name`() {
        val motionEvent =
            MotionEvent.obtain(0L, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 250f, 50f, 0)

        every { composeView.childCount } returns 0

        buildMockLayoutNodeTree(
            targetX = motionEvent.x,
            targetY = motionEvent.y,
            hitIndexes = listOf(3, 4),
            clickableIndexes = listOf(2, 3, 4),
            describableIndexes = listOf(3, 4),
        )

        composeClickEventGenerator.generateClick(motionEvent)

        val events = openTelemetryRule.logRecords
        assertThat(events).hasSize(2)

        var event = events[0]
        OpenTelemetryAssertions
            .assertThat(event)
            .hasEventName(APP_SCREEN_CLICK_EVENT_NAME)
            .hasAttributesSatisfyingExactly(
                equalTo(APP_SCREEN_COORDINATE_X_KEY, motionEvent.x.toLong()),
                equalTo(APP_SCREEN_COORDINATE_Y_KEY, motionEvent.y.toLong()),
            )

        event = events[1]
        assertThat(event)
            .hasEventName(APP_WIDGET_CLICK_EVENT_NAME)
            .hasAttributesSatisfying(
                equalTo(APP_WIDGET_ID_KEY, "3"),
                equalTo(APP_WIDGET_NAME_KEY, "clickMe"),
            )
    }

    private fun createMockLayoutNode(
        targetX: Float = 0f,
        targetY: Float = 0f,
        hitOffset: IntArray = intArrayOf(10, 20),
        id: Int = 100,
        hit: Boolean = false,
        clickable: Boolean = false,
        useDescription: Boolean = false,
    ): LayoutNode {
        val mockNode = mockkClass(LayoutNode::class)
        every { mockNode.isPlaced } returns true
        every { mockNode.parent } returns null

        val bounds =
            if (hit) {
                Rect(
                    left = targetX - hitOffset[0],
                    right = targetX + hitOffset[0],
                    top = targetY - hitOffset[1],
                    bottom = targetY + hitOffset[1],
                )
            } else {
                Rect(
                    left = targetX + hitOffset[0],
                    right = targetX + hitOffset[0],
                    top = targetY + hitOffset[1],
                    bottom = targetY + hitOffset[1],
                )
            }

        val mockModifierInfo = mockkClass(ModifierInfo::class)
        every { mockNode.getModifierInfo() } returns listOf(mockModifierInfo)
        if (clickable) {
            every { mockModifierInfo.modifier } returns semanticsModifier

            every { semanticsModifier.semanticsConfiguration } returns semanticsConfiguration
            every { semanticsConfiguration.contains(eq(SemanticsActions.OnClick)) } returns true

            if (useDescription) {
                every { semanticsConfiguration.getOrNull(eq(SemanticsActions.OnClick)) } returns null
                every { semanticsConfiguration.getOrNull(eq(SemanticsProperties.ContentDescription)) } returns
                    listOf(
                        "clickMe",
                    )
            } else {
                every { semanticsConfiguration.getOrNull(eq(SemanticsActions.OnClick)) } returns
                    AccessibilityAction<() -> Boolean>("click") { true }
            }

            every { mockNode.semanticsId } returns id
        } else {
            every { mockModifierInfo.modifier } returns modifier
        }

        every { composeLayoutNodeUtil.getLayoutNodeBoundsInWindow(mockNode) } returns bounds
        every { composeLayoutNodeUtil.getLayoutNodePositionInWindow(mockNode) } returns
            Offset(
                x = bounds.left,
                y = bounds.top,
            )

        return mockNode
    }

    private fun buildMockLayoutNodeTree(
        targetX: Float,
        targetY: Float,
        hitIndexes: List<Int> = emptyList(),
        clickableIndexes: List<Int> = emptyList(),
        describableIndexes: List<Int> = emptyList(),
    ) {
        val nodeList = mutableListOf<LayoutNode>()
        for (i in 0 until 5) {
            nodeList.add(
                createMockLayoutNode(
                    targetX = targetX,
                    targetY = targetY,
                    id = i,
                    hit = hitIndexes.contains(i),
                    clickable = clickableIndexes.contains(i),
                    useDescription = describableIndexes.contains(i),
                ),
            )
        }

        every { nodeList[0].zSortedChildren } returns mutableVectorOf(nodeList[1], nodeList[2])
        every { nodeList[1].zSortedChildren } returns mutableVectorOf(nodeList[4], nodeList[3])
        every { nodeList[2].zSortedChildren } returns mutableVectorOf()

        every { nodeList[3].zSortedChildren } returns mutableVectorOf()
        every { nodeList[4].zSortedChildren } returns mutableVectorOf()
        every { composeView.root } returns nodeList[0]
    }

    private fun buildMockLayoutNodeTreeWithTestTags(
        targetX: Float,
        targetY: Float,
        hitIndexes: List<Int> = emptyList(),
        clickableIndexes: List<Int> = emptyList(),
        testTagIndexes: Map<Int, String> = emptyMap(),
    ) {
        val nodeList = mutableListOf<LayoutNode>()
        for (i in 0 until 5) {
            val tag = testTagIndexes[i]
            if (tag != null) {
                nodeList.add(
                    createMockLayoutNodeWithTestTag(
                        targetX = targetX,
                        targetY = targetY,
                        id = i,
                        hit = hitIndexes.contains(i),
                        clickable = clickableIndexes.contains(i),
                        testTag = tag,
                    ),
                )
            } else {
                nodeList.add(
                    createMockLayoutNode(
                        targetX = targetX,
                        targetY = targetY,
                        id = i,
                        hit = hitIndexes.contains(i),
                        clickable = clickableIndexes.contains(i),
                    ),
                )
            }
        }

        for (node in nodeList) {
            every { node.parent } returns null
        }

        every { nodeList[0].zSortedChildren } returns mutableVectorOf(nodeList[1], nodeList[2])
        every { nodeList[1].zSortedChildren } returns mutableVectorOf(nodeList[4], nodeList[3])
        every { nodeList[2].zSortedChildren } returns mutableVectorOf()

        every { nodeList[3].zSortedChildren } returns mutableVectorOf()
        every { nodeList[4].zSortedChildren } returns mutableVectorOf()
        every { composeView.root } returns nodeList[0]
    }

    private fun createMockLayoutNodeWithTestTag(
        targetX: Float = 0f,
        targetY: Float = 0f,
        hitOffset: IntArray = intArrayOf(10, 20),
        id: Int = 100,
        hit: Boolean = false,
        clickable: Boolean = false,
        testTag: String = "",
    ): LayoutNode {
        val mockNode = mockkClass(LayoutNode::class)
        every { mockNode.isPlaced } returns true
        every { mockNode.parent } returns null
        val bounds =
            if (hit) {
                Rect(
                    left = targetX - hitOffset[0],
                    right = targetX + hitOffset[0],
                    top = targetY - hitOffset[1],
                    bottom = targetY + hitOffset[1],
                )
            } else {
                Rect(
                    left = targetX + hitOffset[0],
                    right = targetX + hitOffset[0],
                    top = targetY + hitOffset[1],
                    bottom = targetY + hitOffset[1],
                )
            }
        val tagSemanticsConfig = mockkClass(SemanticsConfiguration::class)
        if (testTag.isNotEmpty()) {
            every { tagSemanticsConfig.getOrNull(eq(SemanticsProperties.TestTag)) } returns testTag
        } else {
            every { tagSemanticsConfig.getOrNull(eq(SemanticsProperties.TestTag)) } returns null
        }
        if (clickable) {
            every { tagSemanticsConfig.contains(eq(SemanticsActions.OnClick)) } returns true
            every { tagSemanticsConfig.getOrNull(eq(SemanticsActions.OnClick)) } returns
                AccessibilityAction<() -> Boolean>("click") { true }
            every { tagSemanticsConfig.getOrNull(eq(SemanticsProperties.ContentDescription)) } returns null
        } else {
            every { tagSemanticsConfig.contains(eq(SemanticsActions.OnClick)) } returns false
        }

        val tagSemanticsModifier = mockkClass(SemanticsModifier::class)
        every { tagSemanticsModifier.semanticsConfiguration } returns tagSemanticsConfig

        val tagModifierInfo = mockkClass(ModifierInfo::class)
        every { tagModifierInfo.modifier } returns tagSemanticsModifier
        every { mockNode.getModifierInfo() } returns listOf(tagModifierInfo)
        every { mockNode.semanticsId } returns id
        every { composeLayoutNodeUtil.getLayoutNodeBoundsInWindow(mockNode) } returns bounds
        every { composeLayoutNodeUtil.getLayoutNodePositionInWindow(mockNode) } returns
            Offset(
                x = bounds.left,
                y = bounds.top,
            )
        return mockNode
    }
}
