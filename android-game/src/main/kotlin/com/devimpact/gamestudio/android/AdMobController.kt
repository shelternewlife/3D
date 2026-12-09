package com.devimpact.gamestudio.android

import android.app.Activity
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.gms.ads.*
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAd
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAdLoadCallback
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import java.util.concurrent.TimeUnit

internal class AdMobController(private val activity: Activity) {
    private var initialized = false
    private var destroyed = false
    private var banner: AdView? = null
    private var interstitial: InterstitialAd? = null
    private var rewarded: RewardedAd? = null
    private var rewardedInterstitial: RewardedInterstitialAd? = null
    private var appOpen: AppOpenAd? = null
    private var nativeAd: NativeAd? = null
    private var bannerSlot: FrameLayout? = null
    private var nativeSlot: FrameLayout? = null
    private var lastInterstitialAt = 0L
    private var interstitialCount = 0
    private var lastAppOpenAt = 0L
    private var wasBackgrounded = false
    private var showingFullScreenAd = false
    private val testMode get() = BuildConfig.ADMOB_TEST_MODE
    private fun unit(configured: String, sample: String) = if (testMode) sample else configured.trim()

    fun start() {
        if (destroyed || !BuildConfig.ADMOB_ENABLED) return
        val info = UserMessagingPlatform.getConsentInformation(activity)
        info.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                if (info.canRequestAds()) initializeAds()
            }
        }, { if (info.canRequestAds()) initializeAds() })
        if (info.canRequestAds()) initializeAds()
    }

    private fun initializeAds() {
        if (initialized || destroyed || !BuildConfig.ADMOB_ENABLED) return
        initialized = true
        MobileAds.setRequestConfiguration(RequestConfiguration.Builder().setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_G).build())
        MobileAds.initialize(activity) {
            activity.runOnUiThread {
                loadBanner(); loadInterstitial(); loadRewarded(); loadRewardedInterstitial(); loadAppOpen(); loadNative()
            }
        }
    }

    fun attachBanner(slot: FrameLayout) { bannerSlot = slot; if (initialized) loadBanner() }
    private fun loadBanner() {
        val slot = bannerSlot ?: return
        if (!initialized || !BuildConfig.ADMOB_BANNER_ENABLED || banner != null || destroyed) return
        val widthPx = if (slot.width > 0) slot.width else activity.resources.displayMetrics.widthPixels
        val widthDp = (widthPx / activity.resources.displayMetrics.density).toInt().coerceAtLeast(320)
        banner = AdView(activity).apply {
            adUnitId = unit(BuildConfig.ADMOB_BANNER_UNIT_ID, "ca-app-pub-3940256099942544/9214589741")
            setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp))
            adListener = object : AdListener() {
                override fun onAdLoaded() { slot.visibility = android.view.View.VISIBLE }
                override fun onAdFailedToLoad(error: LoadAdError) { slot.visibility = android.view.View.GONE }
            }
            loadAd(AdRequest.Builder().build())
        }
        slot.removeAllViews(); slot.addView(banner, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
    }

    private fun loadInterstitial() {
        if (!initialized || !BuildConfig.ADMOB_INTERSTITIAL_ENABLED || destroyed) return
        InterstitialAd.load(activity, unit(BuildConfig.ADMOB_INTERSTITIAL_UNIT_ID, "ca-app-pub-3940256099942544/1033173712"), AdRequest.Builder().build(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) { interstitial = ad }
            override fun onAdFailedToLoad(error: LoadAdError) { interstitial = null }
        })
    }
    fun showInterstitial() {
        val ad = interstitial ?: return
        val now = System.currentTimeMillis()
        if (now - lastInterstitialAt < TimeUnit.SECONDS.toMillis(90) || interstitialCount >= 4) return
        interstitial = null; lastInterstitialAt = now; interstitialCount++
        showingFullScreenAd = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() { showingFullScreenAd = false; loadInterstitial() }
            override fun onAdFailedToShowFullScreenContent(error: AdError) { showingFullScreenAd = false; loadInterstitial() }
        }
        ad.show(activity)
    }

    private fun loadRewarded() {
        if (!initialized || !BuildConfig.ADMOB_REWARDED_ENABLED || destroyed) return
        RewardedAd.load(activity, unit(BuildConfig.ADMOB_REWARDED_UNIT_ID, "ca-app-pub-3940256099942544/5224354917"), AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedAd) { rewarded = ad }
            override fun onAdFailedToLoad(error: LoadAdError) { rewarded = null }
        })
    }
    fun showRewarded(onReward: () -> Unit) {
        val ad = rewarded ?: return; rewarded = null
        showingFullScreenAd = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() { showingFullScreenAd = false; loadRewarded() }
            override fun onAdFailedToShowFullScreenContent(error: AdError) { showingFullScreenAd = false; loadRewarded() }
        }
        ad.show(activity) { onReward() }
    }

    private fun loadRewardedInterstitial() {
        if (!initialized || !BuildConfig.ADMOB_REWARDED_INTERSTITIAL_ENABLED || destroyed) return
        RewardedInterstitialAd.load(activity, unit(BuildConfig.ADMOB_REWARDED_INTERSTITIAL_UNIT_ID, "ca-app-pub-3940256099942544/5354046379"), AdRequest.Builder().build(), object : RewardedInterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedInterstitialAd) { rewardedInterstitial = ad }
            override fun onAdFailedToLoad(error: LoadAdError) { rewardedInterstitial = null }
        })
    }
    fun showRewardedInterstitial(onReward: () -> Unit) {
        val ad = rewardedInterstitial ?: return; rewardedInterstitial = null
        showingFullScreenAd = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() { showingFullScreenAd = false; loadRewardedInterstitial() }
            override fun onAdFailedToShowFullScreenContent(error: AdError) { showingFullScreenAd = false; loadRewardedInterstitial() }
        }
        ad.show(activity) { onReward() }
    }

    private fun loadAppOpen() {
        if (!initialized || !BuildConfig.ADMOB_APP_OPEN_ENABLED || destroyed) return
        AppOpenAd.load(activity, unit(BuildConfig.ADMOB_APP_OPEN_UNIT_ID, "ca-app-pub-3940256099942544/9257395921"), AdRequest.Builder().build(), object : AppOpenAd.AppOpenAdLoadCallback() {
            override fun onAdLoaded(ad: AppOpenAd) { appOpen = ad }
            override fun onAdFailedToLoad(error: LoadAdError) { appOpen = null }
        })
    }
    fun onPause() { if (!showingFullScreenAd) wasBackgrounded = true; banner?.pause() }
    fun onActivityResume() { banner?.resume() }
    fun onResume() {
        if (!wasBackgrounded) return
        wasBackgrounded = false
        val ad = appOpen
        if (BuildConfig.ADMOB_APP_OPEN_ENABLED && ad != null && System.currentTimeMillis() - lastAppOpenAt >= TimeUnit.HOURS.toMillis(4)) {
            appOpen = null; lastAppOpenAt = System.currentTimeMillis(); showingFullScreenAd = true
            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdDismissedFullScreenContent() { showingFullScreenAd = false; loadAppOpen() }
                override fun onAdFailedToShowFullScreenContent(error: AdError) { showingFullScreenAd = false; loadAppOpen() }
            }
            ad.show(activity)
        } else if (appOpen == null) loadAppOpen()
    }

    fun attachNativeSlot(slot: FrameLayout) { nativeSlot = slot; if (initialized) loadNative() }
    private fun loadNative() {
        val slot = nativeSlot ?: return
        if (!initialized || !BuildConfig.ADMOB_NATIVE_ENABLED || destroyed) return
        AdLoader.Builder(activity, unit(BuildConfig.ADMOB_NATIVE_UNIT_ID, "ca-app-pub-3940256099942544/2247696110"))
            .forNativeAd { ad ->
                nativeAd?.destroy(); nativeAd = ad
                val view = com.google.android.gms.ads.nativead.NativeAdView(activity)
                val card = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 8, 12, 8); setBackgroundColor(0xFFEFEFEF.toInt()) }
                val label = TextView(activity).apply { text = "Ad"; textSize = 10f }
                val headline = TextView(activity).apply { textSize = 14f; setTextColor(0xFF111111.toInt()) }
                val body = TextView(activity).apply { textSize = 12f; setTextColor(0xFF333333.toInt()) }
                val cta = Button(activity)
                card.addView(label); card.addView(headline); card.addView(body); card.addView(cta); view.addView(card)
                view.headlineView = headline; view.bodyView = body; view.callToActionView = cta
                headline.text = ad.headline; body.text = ad.body.orEmpty(); body.visibility = if (ad.body.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
                cta.text = ad.callToAction.orEmpty(); cta.visibility = if (ad.callToAction.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
                view.setNativeAd(ad); slot.removeAllViews(); slot.addView(view, ViewGroup.LayoutParams(-1, -2)); slot.visibility = android.view.View.VISIBLE
            }
            .withNativeAdOptions(NativeAdOptions.Builder().build()).build().loadAd(AdRequest.Builder().build())
    }
    fun showPrivacyOptions() { UserMessagingPlatform.showPrivacyOptionsForm(activity) { } }
    fun destroy() {
        destroyed = true; banner?.destroy(); banner = null; nativeAd?.destroy(); nativeAd = null
        bannerSlot?.removeAllViews(); nativeSlot?.removeAllViews(); interstitial = null; rewarded = null; rewardedInterstitial = null; appOpen = null
    }
}
