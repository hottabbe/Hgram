package xyz.nextalone.nagram.hgram;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.hgram.privacy.HgramContentPolicy;

/** Single decision point for hiding Telegram-sponsored messages. */
public final class HgramAdsFilter {

    private HgramAdsFilter() {
    }

    public static boolean shouldHide(MessageObject message) {
        if (message == null || message.messageOwner == null) {
            return false;
        }
        return shouldHide(message.messageOwner.hide, message.isSponsored(),
                isHideSponsoredEnabled());
    }

    /** Pure form used by unit tests; ordinary channel ads are intentionally not included. */
    public static boolean shouldHide(boolean ownerHide, boolean sponsored, boolean hideSponsoredEnabled) {
        return ownerHide || (sponsored && hideSponsoredEnabled);
    }

    public static boolean isHideSponsoredEnabled() {
        return HgramContentPolicy.hideSponsored();
    }
}
