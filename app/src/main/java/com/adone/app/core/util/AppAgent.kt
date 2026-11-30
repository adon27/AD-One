package com.adone.app.core.util

import com.adone.app.BuildConfig

/**
 * The User-Agent AD ONE sends on its own requests (news feeds, library updates, website icons, model downloads,
 * online AI providers). It says honestly which app is asking and where to find it, and nothing about the phone
 * or the person using it.
 */
object AppAgent {
    val USER_AGENT: String = "AD-ONE/" + BuildConfig.VERSION_NAME + " (Android; +https://github.com/adon27/AD-One)"
}
