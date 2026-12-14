package com.example.myapplicationproject

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import org.junit.Test
import org.junit.runner.RunWith

/** Run after the user grants notifications; no production records are changed. */
@RunWith(AndroidJUnit4::class)
class NavigationSmokeTest {
    @Test fun primaryNavigationAndSettingsLifecycleWork() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            instrumentation.waitForIdleSync()
            onView(withId(R.id.nav_wake)).perform(click())
            onView(withId(R.id.wakeCreateSelf)).check(matches(isDisplayed()))
            onView(withId(R.id.wakeCreateSelf)).perform(click())
            onView(withId(R.id.wakeRecipient)).check(matches(isDisplayed()))
            onView(withId(R.id.nav_profile)).perform(click())
            onView(withId(R.id.tvAccountTitle)).check(matches(isDisplayed()))
            onView(withId(R.id.nav_records)).perform(click())
            onView(withId(R.id.tvStats)).check(matches(isDisplayed()))
            onView(withId(R.id.nav_home)).perform(click())
            onView(withId(R.id.tvAppHeader)).check(matches(isDisplayed()))
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
