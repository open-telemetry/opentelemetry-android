/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.android.instrumentation.fragment

import androidx.fragment.app.Fragment
import io.mockk.every
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.android.instrumentation.common.ScreenNameExtractor
import io.opentelemetry.android.internal.services.visiblescreen.VisibleScreenTracker
import io.opentelemetry.android.semconv.AppAttributes.APP_SCREEN_PREVIOUS_NAME_KEY
import io.opentelemetry.android.semconv.FragmentAttributes.FRAGMENT_NAME_KEY
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanId
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.context.Context
import io.opentelemetry.kotlin.semconv.AppAttributes.APP_SCREEN_NAME
import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.sdk.testing.junit5.OpenTelemetryExtension
import io.opentelemetry.sdk.trace.data.EventData
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(IncubatingApi::class)
@ExtendWith(MockKExtension::class)
internal class RumFragmentLifecycleCallbacksTest {
    private companion object {
        @RegisterExtension
        val otelTesting: OpenTelemetryExtension = OpenTelemetryExtension.create()
    }

    @RelaxedMockK
    private lateinit var visibleScreenTracker: VisibleScreenTracker
    private lateinit var tracer: Tracer

    @RelaxedMockK
    private lateinit var screenNameExtractor: ScreenNameExtractor

    @BeforeEach
    fun setup() {
        tracer = otelTesting.openTelemetry.getTracer("testTracer")
        every { screenNameExtractor.extract(any()) } returns "Fragment"
        every { visibleScreenTracker.previouslyVisibleScreen } returns null
    }

    @Test
    fun fragmentCreation() {
        val fragment = mockk<Fragment>()
        fragmentCallbackTestHarness.runFragmentCreationLifecycle(fragment)

        val spans = otelTesting.spans
        assertEquals(1, spans.size)

        val spanData = spans[0]

        assertEquals("Created", spanData.name)
        assertEquals(
            fragment.javaClass.simpleName,
            spanData.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            spanData.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertNull(spanData.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        val events = spanData.events
        assertEquals(7, events.size)
        checkEventExists(events, "fragmentPreAttached")
        checkEventExists(events, "fragmentAttached")
        checkEventExists(events, "fragmentPreCreated")
        checkEventExists(events, "fragmentCreated")
        checkEventExists(events, "fragmentViewCreated")
        checkEventExists(events, "fragmentStarted")
        checkEventExists(events, "fragmentResumed")
    }

    @Test
    fun fragmentRestored() {
        every { visibleScreenTracker.previouslyVisibleScreen } returns "previousScreen"
        val testHarness = fragmentCallbackTestHarness

        val fragment = mockk<Fragment>()
        testHarness.runFragmentRestoredLifecycle(fragment)

        val spans = otelTesting.spans
        assertEquals(1, spans.size)

        val spanData = spans[0]

        assertEquals("Restored", spanData.name)
        assertEquals(
            fragment.javaClass.simpleName,
            spanData.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            spanData.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertEquals(
            "previousScreen",
            spanData.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY),
        )

        val events = spanData.events
        assertEquals(3, events.size)
        checkEventExists(events, "fragmentViewCreated")
        checkEventExists(events, "fragmentStarted")
        checkEventExists(events, "fragmentResumed")
    }

    @Test
    fun fragmentResumed() {
        val testHarness = fragmentCallbackTestHarness

        val fragment = mockk<Fragment>()
        testHarness.runFragmentResumedLifecycle(fragment)

        val spans = otelTesting.spans
        assertEquals(1, spans.size)

        val spanData = spans[0]

        assertEquals("Resumed", spanData.name)
        assertEquals(
            fragment.javaClass.simpleName,
            spanData.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertNull(spanData.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        val events = spanData.events
        assertEquals(1, events.size)
        checkEventExists(events, "fragmentResumed")
    }

    @Test
    fun fragmentPaused() {
        val testHarness = fragmentCallbackTestHarness

        val fragment = mockk<Fragment>()
        // calls onFragmentPaused() and onFragmentStopped()
        testHarness.runFragmentPausedLifecycle(fragment)

        val spans = otelTesting.spans
        // one paused, one stopped
        assertEquals(2, spans.size)

        val spanData = spans[0]

        assertEquals("Paused", spanData.name)
        assertEquals(
            fragment.javaClass.simpleName,
            spanData.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            spanData.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertNull(spanData.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        val events = spanData.events
        assertEquals(1, events.size)
        checkEventExists(events, "fragmentPaused")

        val stopSpan = spans[1]

        assertEquals("Stopped", stopSpan.name)
        assertEquals(
            fragment.javaClass.simpleName,
            stopSpan.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            stopSpan.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertNull(stopSpan.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        val stopEvents = stopSpan.events
        assertEquals(1, stopEvents.size)
        checkEventExists(stopEvents, "fragmentStopped")
    }

    @Test
    fun fragmentDetachedFromActive() {
        val testHarness = fragmentCallbackTestHarness

        val fragment = mockk<Fragment>()
        testHarness.runFragmentDetachedFromActiveLifecycle(fragment)

        val spans = otelTesting.spans

        assertEquals(4, spans.size)

        val pauseSpan = spans[0]
        val stopSpan = spans[1]

        assertEquals("Paused", pauseSpan.name)
        assertEquals(
            fragment.javaClass.simpleName,
            pauseSpan.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            pauseSpan.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertNull(pauseSpan.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        var events: List<EventData> = pauseSpan.events
        assertEquals(1, events.size)
        checkEventExists(events, "fragmentPaused")

        assertEquals("Stopped", stopSpan.name)
        assertEquals(
            fragment.javaClass.simpleName,
            stopSpan.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            stopSpan.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertNull(stopSpan.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        val stopEvents = stopSpan.events
        assertEquals(1, stopEvents.size)
        checkEventExists(stopEvents, "fragmentStopped")

        val destroyViewSpan = spans[2]

        assertEquals("ViewDestroyed", destroyViewSpan.name)
        assertEquals(
            fragment.javaClass.simpleName,
            destroyViewSpan.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            destroyViewSpan.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertNull(destroyViewSpan.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        events = destroyViewSpan.events
        assertEquals(1, events.size)
        checkEventExists(events, "fragmentViewDestroyed")

        val detachSpan = spans[3]

        assertEquals("Destroyed", detachSpan.name)
        Assertions.assertNotNull(
            detachSpan.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertNull(detachSpan.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        events = detachSpan.events
        assertEquals(2, events.size)
        checkEventExists(events, "fragmentDestroyed")
        checkEventExists(events, "fragmentDetached")
    }

    @Test
    fun fragmentDestroyedFromStopped() {
        val testHarness = fragmentCallbackTestHarness

        val fragment = mockk<Fragment>()
        testHarness.runFragmentViewDestroyedFromStoppedLifecycle(fragment)

        val spans = otelTesting.spans
        assertEquals(1, spans.size)

        val span = spans[0]

        assertEquals("ViewDestroyed", span.name)
        assertEquals(
            fragment.javaClass.simpleName,
            span.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            span.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertNull(span.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        val events = span.events
        assertEquals(1, events.size)
        checkEventExists(events, "fragmentViewDestroyed")
    }

    @Test
    fun fragmentDetachedFromStopped() {
        val testHarness = fragmentCallbackTestHarness

        val fragment = mockk<Fragment>()
        testHarness.runFragmentDetachedFromStoppedLifecycle(fragment)

        val spans = otelTesting.spans
        assertEquals(2, spans.size)

        val destroyViewSpan = spans[0]

        assertEquals("ViewDestroyed", destroyViewSpan.name)
        assertEquals(
            fragment.javaClass.simpleName,
            destroyViewSpan.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            destroyViewSpan.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertNull(destroyViewSpan.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        var events: List<EventData> = destroyViewSpan.events
        assertEquals(1, events.size)
        checkEventExists(events, "fragmentViewDestroyed")

        val detachSpan = spans[1]

        assertEquals("Destroyed", detachSpan.name)
        assertEquals(
            fragment.javaClass.simpleName,
            detachSpan.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertNull(detachSpan.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        events = detachSpan.events
        assertEquals(2, events.size)
        checkEventExists(events, "fragmentDestroyed")
        checkEventExists(events, "fragmentDetached")
    }

    @Test
    fun fragmentDetached() {
        val testHarness = fragmentCallbackTestHarness

        val fragment = mockk<Fragment>()
        testHarness.runFragmentDetachedLifecycle(fragment)

        val spans = otelTesting.spans
        assertEquals(1, spans.size)

        val detachSpan = spans[0]

        assertEquals("Detached", detachSpan.name)
        assertEquals(
            fragment.javaClass.simpleName,
            detachSpan.attributes.get(stringKey(APP_SCREEN_NAME)),
        )
        assertEquals(
            fragment.javaClass.simpleName,
            detachSpan.attributes.get(FRAGMENT_NAME_KEY),
        )
        assertNull(detachSpan.attributes.get(APP_SCREEN_PREVIOUS_NAME_KEY))

        val events = detachSpan.events
        assertEquals(1, events.size)
        checkEventExists(events, "fragmentDetached")
    }

    @Test
    fun multipleInstancesOfSameFragmentClassHaveIndependentTracersAndScreenNames() {
        val fragment1 = mockk<Fragment>()
        val fragment2 = mockk<Fragment>()
        every { screenNameExtractor.extract(fragment1) } returns "Page1"
        every { screenNameExtractor.extract(fragment2) } returns "Page2"

        val callbacks =
            RumFragmentLifecycleCallbacks(
                tracer,
                visibleScreenTracker::previouslyVisibleScreen,
                screenNameExtractor,
            )
        val testHarness = FragmentCallbackTestHarness(callbacks)

        testHarness.runFragmentCreationLifecycle(fragment1)
        testHarness.runFragmentCreationLifecycle(fragment2)

        val spans = otelTesting.spans
        assertEquals(2, spans.size)

        val span1 = spans[0]
        val span2 = spans[1]

        assertEquals("Created", span1.name)
        assertEquals("Page1", span1.attributes.get(stringKey(APP_SCREEN_NAME)))

        assertEquals("Created", span2.name)
        assertEquals("Page2", span2.attributes.get(stringKey(APP_SCREEN_NAME)))
    }

    @Test
    fun detachedFragmentIsEvictedFromTracers() {
        val callbacks =
            RumFragmentLifecycleCallbacks(
                tracer,
                visibleScreenTracker::previouslyVisibleScreen,
                screenNameExtractor,
            )
        val testHarness = FragmentCallbackTestHarness(callbacks)
        val fragment = mockk<Fragment>()

        assertEquals(0, callbacks.activeTracersCount)

        testHarness.runFragmentCreationLifecycle(fragment)
        assertEquals(1, callbacks.activeTracersCount)

        testHarness.runFragmentDetachedLifecycle(fragment)
        assertEquals(0, callbacks.activeTracersCount)
    }

    @Test
    fun interleavedFragmentLifecyclesRestoreOriginalContext() {
        val initialContext = Context.current()

        val fragment1 = mockk<Fragment>()
        val fragment2 = mockk<Fragment>()
        every { screenNameExtractor.extract(fragment1) } returns "Page1"
        every { screenNameExtractor.extract(fragment2) } returns "Page2"

        val callbacks =
            RumFragmentLifecycleCallbacks(
                tracer,
                visibleScreenTracker::previouslyVisibleScreen,
                screenNameExtractor,
            )

        val context = mockk<android.content.Context>()
        val fragmentManager = mockk<androidx.fragment.app.FragmentManager>()

        // Interleaved sequence: preAttach(A) -> preAttach(B) -> resume(A) -> resume(B)
        callbacks.onFragmentPreAttached(fragmentManager, fragment1, context)
        callbacks.onFragmentPreAttached(fragmentManager, fragment2, context)

        callbacks.onFragmentResumed(fragmentManager, fragment1)
        callbacks.onFragmentResumed(fragmentManager, fragment2)

        assertEquals(initialContext, Context.current())

        // Verify later spans do not inherit an already-ended fragment span as parent
        val laterSpan = tracer.spanBuilder("laterSpan").startSpan()
        try {
            assertEquals(initialContext, Context.current())
        } finally {
            laterSpan.end()
        }

        val spans = otelTesting.spans
        assertEquals(3, spans.size)
        assertEquals("Created", spans[0].name)
        assertEquals("Page1", spans[0].attributes.get(stringKey(APP_SCREEN_NAME)))
        assertEquals("Created", spans[1].name)
        assertEquals("Page2", spans[1].attributes.get(stringKey(APP_SCREEN_NAME)))
        assertEquals("laterSpan", spans[2].name)
        assertEquals(SpanId.getInvalid(), spans[2].parentSpanId)
    }

    @Test
    fun interleavedFragmentLifecyclesPreserveInterveningUserScopeWhenUserClosesLast() {
        val initialContext = Context.current()

        val fragment1 = mockk<Fragment>()
        val fragment2 = mockk<Fragment>()
        every { screenNameExtractor.extract(fragment1) } returns "Page1"
        every { screenNameExtractor.extract(fragment2) } returns "Page2"

        val callbacks =
            RumFragmentLifecycleCallbacks(
                tracer,
                visibleScreenTracker::previouslyVisibleScreen,
                screenNameExtractor,
            )
        val context = mockk<android.content.Context>()
        val fragmentManager = mockk<androidx.fragment.app.FragmentManager>()

        // A.start -> B.start -> userSpan.makeCurrent() -> A.end -> B.end -> userScope.close()
        callbacks.onFragmentPreAttached(fragmentManager, fragment1, context)
        callbacks.onFragmentPreAttached(fragmentManager, fragment2, context)

        val userSpan = tracer.spanBuilder("userSpan").startSpan()
        val userScope = userSpan.makeCurrent()
        try {
            assertEquals(userSpan, Span.fromContext(Context.current()))

            callbacks.onFragmentResumed(fragmentManager, fragment1)
            assertEquals(userSpan, Span.fromContext(Context.current()))

            callbacks.onFragmentResumed(fragmentManager, fragment2)
            assertEquals(userSpan, Span.fromContext(Context.current()))
        } finally {
            userScope.close()
            userSpan.end()
        }

        assertEquals(initialContext, Context.current())

        val laterSpan = tracer.spanBuilder("laterSpan").startSpan()
        try {
            assertEquals(initialContext, Context.current())
        } finally {
            laterSpan.end()
        }

        val spans = otelTesting.spans
        assertEquals(4, spans.size)
        assertEquals("laterSpan", spans[3].name)
        assertEquals(SpanId.getInvalid(), spans[3].parentSpanId)
    }

    @Test
    fun interleavedFragmentLifecyclesPreserveInterveningUserScopeWhenUserClosesFirst() {
        val initialContext = Context.current()

        val fragment1 = mockk<Fragment>()
        val fragment2 = mockk<Fragment>()
        every { screenNameExtractor.extract(fragment1) } returns "Page1"
        every { screenNameExtractor.extract(fragment2) } returns "Page2"

        val callbacks =
            RumFragmentLifecycleCallbacks(
                tracer,
                visibleScreenTracker::previouslyVisibleScreen,
                screenNameExtractor,
            )
        val context = mockk<android.content.Context>()
        val fragmentManager = mockk<androidx.fragment.app.FragmentManager>()

        // A.start -> B.start -> userSpan.makeCurrent() -> A.end -> userScope.close() -> B.end
        callbacks.onFragmentPreAttached(fragmentManager, fragment1, context)
        callbacks.onFragmentPreAttached(fragmentManager, fragment2, context)

        val userSpan = tracer.spanBuilder("userSpan").startSpan()
        val userScope = userSpan.makeCurrent()
        try {
            assertEquals(userSpan, Span.fromContext(Context.current()))
            callbacks.onFragmentResumed(fragmentManager, fragment1)
            assertEquals(userSpan, Span.fromContext(Context.current()))
        } finally {
            userScope.close()
            userSpan.end()
        }

        assertEquals(initialContext, Context.current())
        callbacks.onFragmentResumed(fragmentManager, fragment2)
        assertEquals(initialContext, Context.current())

        val laterSpan = tracer.spanBuilder("laterSpan").startSpan()
        try {
            assertEquals(initialContext, Context.current())
        } finally {
            laterSpan.end()
        }

        val spans = otelTesting.spans
        assertEquals(4, spans.size)
        assertEquals("laterSpan", spans[3].name)
        assertEquals(SpanId.getInvalid(), spans[3].parentSpanId)
    }

    @Test
    fun distinctFragmentClassesWithSameSimpleNameAreIsolated() {
        val fragment1 = ContainerA.DetailFragment()
        val fragment2 = ContainerB.DetailFragment()
        every { screenNameExtractor.extract(fragment1) } returns "FeatureA"
        every { screenNameExtractor.extract(fragment2) } returns "FeatureB"

        val callbacks =
            RumFragmentLifecycleCallbacks(
                tracer,
                visibleScreenTracker::previouslyVisibleScreen,
                screenNameExtractor,
            )
        val testHarness = FragmentCallbackTestHarness(callbacks)

        testHarness.runFragmentCreationLifecycle(fragment1)
        testHarness.runFragmentCreationLifecycle(fragment2)

        val spans = otelTesting.spans
        assertEquals(2, spans.size)
        assertEquals("FeatureA", spans[0].attributes.get(stringKey(APP_SCREEN_NAME)))
        assertEquals("DetailFragment", spans[0].attributes.get(FRAGMENT_NAME_KEY))
        assertEquals("FeatureB", spans[1].attributes.get(stringKey(APP_SCREEN_NAME)))
        assertEquals("DetailFragment", spans[1].attributes.get(FRAGMENT_NAME_KEY))
    }

    private class ContainerA {
        class DetailFragment : Fragment()
    }

    private class ContainerB {
        class DetailFragment : Fragment()
    }

    private fun checkEventExists(
        events: List<EventData>,
        eventName: String,
    ) {
        val hasEvent = events.any { e: EventData -> e.name == eventName }
        assertTrue(hasEvent, "Event with name $eventName not found")
    }

    private val fragmentCallbackTestHarness: FragmentCallbackTestHarness
        get() =
            FragmentCallbackTestHarness(
                RumFragmentLifecycleCallbacks(
                    tracer,
                    visibleScreenTracker::previouslyVisibleScreen,
                    screenNameExtractor,
                ),
            )
}
