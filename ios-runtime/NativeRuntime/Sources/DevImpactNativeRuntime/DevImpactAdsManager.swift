import Foundation
import SwiftUI
import UIKit
import GoogleMobileAds
import UserMessagingPlatform

@MainActor
public final class DevImpactAdsManager: ObservableObject, FullScreenContentDelegate {
    public static let shared = DevImpactAdsManager()
    @Published public private(set) var isReady = false
    @Published public private(set) var privacyOptionsRequired = false
    @Published public private(set) var nativeAd: NativeAd?
    private let info = Bundle.main.infoDictionary ?? [:]
    private var interstitial: InterstitialAd?
    private var rewarded: RewardedAd?
    private var rewardedInterstitial: RewardedInterstitialAd?
    private var appOpen: AppOpenAd?
    private var nativeAdLoader: AdLoader?
    private var appOpenLoadedAt: Date?
    private var lastInterstitialAt = Date.distantPast
    private var interstitialCount = 0
    private var isStarting = false
    private var isShowingFullScreenAd = false
    private var lastAppOpenAt = Date.distantPast
    private init() {}
    private var adsEnabled: Bool { (info["DevImpactAdMobEnabled"] as? Bool) == true }
    public var bannerEnabled: Bool { adsEnabled && (info["DevImpactAdMobBannerEnabled"] as? Bool) == true }
    public var rewardedEnabled: Bool { adsEnabled && (info["DevImpactAdMobRewardedEnabled"] as? Bool) == true }
    public var rewardedInterstitialEnabled: Bool { adsEnabled && (info["DevImpactAdMobRewardedInterstitialEnabled"] as? Bool) == true }
    public var nativeEnabled: Bool { adsEnabled && (info["DevImpactAdMobNativeEnabled"] as? Bool) == true }
    private var interstitialEnabled: Bool { adsEnabled && (info["DevImpactAdMobInterstitialEnabled"] as? Bool) == true }
    private var appOpenEnabled: Bool { adsEnabled && (info["DevImpactAdMobAppOpenEnabled"] as? Bool) == true }
    public var bannerUnitID: String { unit("Banner", test: "ca-app-pub-3940256099942544/2435281174") }
    private var nativeUnitID: String { unit("Native", test: "ca-app-pub-3940256099942544/3986624511") }
    private func unit(_ key: String, test: String) -> String {
        if (info["DevImpactAdMobTestMode"] as? Bool) == true { return test }
        return (info["DevImpactAdMob\(key)UnitId"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }
    public func start() {
        guard adsEnabled, !isStarting, !isReady else { return }
        isStarting = true
        ConsentInformation.shared.requestConsentInfoUpdate(with: RequestParameters()) { [weak self] error in
            Task { @MainActor in
                guard let self else { return }
                if let error { NSLog("DevImpact UMP consent update: %@", error.localizedDescription) }
                do { try await ConsentForm.loadAndPresentIfRequired(from: nil) }
                catch { NSLog("DevImpact UMP form: %@", error.localizedDescription) }
                self.privacyOptionsRequired = ConsentInformation.shared.privacyOptionsRequirementStatus == .required
                self.startAdsIfAllowed()
            }
        }
    }
    private func startAdsIfAllowed() {
        guard !isReady, ConsentInformation.shared.canRequestAds else { isStarting = false; return }
        Task { @MainActor in
            _ = await MobileAds.shared.start()
            isReady = true
            isStarting = false
            await loadConfiguredAds()
        }
    }
    private func loadConfiguredAds() async {
        if interstitialEnabled { await loadInterstitial() }
        if rewardedEnabled { await loadRewarded() }
        if rewardedInterstitialEnabled { await loadRewardedInterstitial() }
        if appOpenEnabled { await loadAppOpen() }
        if nativeEnabled { loadNative() }
    }
    private func loadInterstitial() async {
        guard isReady, interstitial == nil else { return }
        do {
            interstitial = try await InterstitialAd.load(with: unit("Interstitial", test: "ca-app-pub-3940256099942544/4411468910"), request: Request())
            interstitial?.fullScreenContentDelegate = self
        } catch { NSLog("DevImpact interstitial load failed: %@", error.localizedDescription) }
    }
    private func loadRewarded() async {
        guard isReady, rewarded == nil else { return }
        do {
            rewarded = try await RewardedAd.load(with: unit("Rewarded", test: "ca-app-pub-3940256099942544/1712485313"), request: Request())
            rewarded?.fullScreenContentDelegate = self
        } catch { NSLog("DevImpact rewarded load failed: %@", error.localizedDescription) }
    }
    private func loadRewardedInterstitial() async {
        guard isReady, rewardedInterstitial == nil else { return }
        do {
            rewardedInterstitial = try await RewardedInterstitialAd.load(with: unit("RewardedInterstitial", test: "ca-app-pub-3940256099942544/6978759866"), request: Request())
            rewardedInterstitial?.fullScreenContentDelegate = self
        } catch { NSLog("DevImpact rewarded interstitial load failed: %@", error.localizedDescription) }
    }
    private func loadAppOpen() async {
        guard isReady, appOpen == nil else { return }
        do {
            appOpen = try await AppOpenAd.load(with: unit("AppOpen", test: "ca-app-pub-3940256099942544/5575463023"), request: Request())
            appOpenLoadedAt = Date()
            appOpen?.fullScreenContentDelegate = self
        } catch { NSLog("DevImpact app-open load failed: %@", error.localizedDescription) }
    }
    private func loadNative() {
        guard isReady, nativeEnabled, nativeAd == nil, nativeAdLoader == nil else { return }
        let loader = AdLoader(adUnitID: nativeUnitID, rootViewController: topViewController(), adTypes: [.native], options: nil)
        loader.delegate = nativeDelegate
        nativeAdLoader = loader
        loader.load(Request())
    }
    private lazy var nativeDelegate = DevImpactNativeAdLoaderDelegate { [weak self] ad in
        self?.nativeAd = ad
        self?.nativeAdLoader = nil
    } onFailure: { [weak self] error in
        NSLog("DevImpact native ad load failed: %@", error.localizedDescription)
        self?.nativeAdLoader = nil
    }

    private func topViewController() -> UIViewController? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let root = scenes.flatMap { $0.windows }.first(where: { $0.isKeyWindow })?.rootViewController
        return root?.presentedViewController ?? root
    }
    public func showInterstitial() {
        guard interstitialEnabled, isReady, !isShowingFullScreenAd, interstitialCount < 4,
              Date().timeIntervalSince(lastInterstitialAt) >= 90,
              let ad = interstitial, let controller = topViewController() else { return }
        interstitial = nil; interstitialCount += 1; lastInterstitialAt = Date()
        isShowingFullScreenAd = true
        ad.present(from: controller)
    }
    public func showRewarded(onReward: @escaping () -> Void) {
        guard rewardedEnabled, isReady, !isShowingFullScreenAd,
              let ad = rewarded, let controller = topViewController() else { return }
        rewarded = nil; isShowingFullScreenAd = true
        ad.present(from: controller) { onReward() }
    }
    public func showRewardedInterstitial(onReward: @escaping () -> Void) {
        guard rewardedInterstitialEnabled, isReady, !isShowingFullScreenAd,
              let ad = rewardedInterstitial, let controller = topViewController() else { return }
        rewardedInterstitial = nil; isShowingFullScreenAd = true
        ad.present(from: controller) { onReward() }
    }
    public func showAppOpenIfAvailable() {
        guard appOpenEnabled, isReady, !isShowingFullScreenAd,
              Date().timeIntervalSince(lastAppOpenAt) >= 4 * 60 * 60,
              let ad = appOpen, let loadedAt = appOpenLoadedAt,
              Date().timeIntervalSince(loadedAt) < 4 * 60 * 60,
              let controller = topViewController() else {
            Task { await loadAppOpen() }; return
        }
        appOpen = nil; appOpenLoadedAt = nil; lastAppOpenAt = Date()
        isShowingFullScreenAd = true
        ad.present(from: controller)
    }
    public func showPrivacyOptions() async {
        guard privacyOptionsRequired else { return }
        do {
            try await ConsentForm.presentPrivacyOptionsForm(from: topViewController())
            privacyOptionsRequired = ConsentInformation.shared.privacyOptionsRequirementStatus == .required
        } catch { NSLog("DevImpact privacy options failed: %@", error.localizedDescription) }
    }
    public func adDidDismissFullScreenContent(_ ad: FullScreenPresentingAd) {
        isShowingFullScreenAd = false
        nativeAd = nil
        Task { await loadConfiguredAds() }
    }
    public func ad(_ ad: FullScreenPresentingAd, didFailToPresentFullScreenContentWithError error: Error) {
        isShowingFullScreenAd = false
        NSLog("DevImpact full-screen ad failed: %@", error.localizedDescription)
        Task { await loadConfiguredAds() }
    }
}
public struct DevImpactBannerView: UIViewRepresentable {
    public let adUnitID: String
    public init(adUnitID: String) { self.adUnitID = adUnitID }
    public func makeUIView(context: Context) -> BannerView {
        let width = max(320, UIScreen.main.bounds.width)
        let banner = BannerView(adSize: largeAnchoredAdaptiveBanner(width: width))
        banner.adUnitID = adUnitID
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        banner.rootViewController = scenes.flatMap { $0.windows }.first(where: { $0.isKeyWindow })?.rootViewController
        banner.load(Request())
        return banner
    }
    public func updateUIView(_ uiView: BannerView, context: Context) {}
}
public struct DevImpactNativeAdCard: UIViewRepresentable {
    public let nativeAd: NativeAd
    public init(nativeAd: NativeAd) { self.nativeAd = nativeAd }
    public func makeUIView(context: Context) -> NativeAdView {
        let adView = NativeAdView()
        adView.backgroundColor = .secondarySystemBackground
        adView.layer.cornerRadius = 12
        adView.clipsToBounds = true
        let attribution = UILabel()
        attribution.text = "Ad"
        attribution.font = .boldSystemFont(ofSize: 10)
        attribution.textColor = .secondaryLabel
        let headline = UILabel()
        headline.font = .boldSystemFont(ofSize: 16)
        headline.numberOfLines = 2
        adView.headlineView = headline
        let icon = UIImageView()
        icon.contentMode = .scaleAspectFit
        icon.clipsToBounds = true
        adView.iconView = icon
        let headlineRow = UIStackView(arrangedSubviews: [icon, headline])
        headlineRow.axis = .horizontal
        headlineRow.alignment = .center
        headlineRow.spacing = 10
        NSLayoutConstraint.activate([icon.widthAnchor.constraint(equalToConstant: 48), icon.heightAnchor.constraint(equalToConstant: 48)])
        let body = UILabel()
        body.font = .systemFont(ofSize: 13)
        body.numberOfLines = 3
        adView.bodyView = body
        let advertiser = UILabel()
        advertiser.font = .systemFont(ofSize: 11)
        advertiser.textColor = .secondaryLabel
        adView.advertiserView = advertiser
        let media = MediaView()
        media.contentMode = .scaleAspectFit
        adView.mediaView = media
        let cta = UIButton(type: .system)
        cta.titleLabel?.font = .boldSystemFont(ofSize: 14)
        cta.backgroundColor = .systemBlue
        cta.setTitleColor(.white, for: .normal)
        cta.layer.cornerRadius = 8
        cta.isUserInteractionEnabled = false
        adView.callToActionView = cta
        let stack = UIStackView(arrangedSubviews: [attribution, headlineRow, body, advertiser, media, cta])
        stack.axis = .vertical
        stack.spacing = 7
        stack.translatesAutoresizingMaskIntoConstraints = false
        adView.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: adView.leadingAnchor, constant: 12),
            stack.trailingAnchor.constraint(equalTo: adView.trailingAnchor, constant: -12),
            stack.topAnchor.constraint(equalTo: adView.topAnchor, constant: 10),
            stack.bottomAnchor.constraint(equalTo: adView.bottomAnchor, constant: -10),
            media.heightAnchor.constraint(equalToConstant: 100),
            cta.heightAnchor.constraint(equalToConstant: 36)
        ])
        return adView
    }
    public func updateUIView(_ adView: NativeAdView, context: Context) {
        (adView.headlineView as? UILabel)?.text = nativeAd.headline
        (adView.bodyView as? UILabel)?.text = nativeAd.body
        (adView.advertiserView as? UILabel)?.text = nativeAd.advertiser
        (adView.iconView as? UIImageView)?.image = nativeAd.icon?.image
        (adView.mediaView as? MediaView)?.mediaContent = nativeAd.mediaContent
        (adView.callToActionView as? UIButton)?.setTitle(nativeAd.callToAction, for: .normal)
        adView.nativeAd = nativeAd
    }
}
@MainActor
private final class DevImpactNativeAdLoaderDelegate: NSObject, NativeAdLoaderDelegate {
    private let onAd: (NativeAd) -> Void
    private let onFailure: (Error) -> Void
    init(onAd: @escaping (NativeAd) -> Void, onFailure: @escaping (Error) -> Void) {
        self.onAd = onAd
        self.onFailure = onFailure
    }
    func adLoader(_ adLoader: AdLoader, didReceive nativeAd: NativeAd) { onAd(nativeAd) }
    func adLoader(_ adLoader: AdLoader, didFailToReceiveAdWithError error: Error) { onFailure(error) }
}

