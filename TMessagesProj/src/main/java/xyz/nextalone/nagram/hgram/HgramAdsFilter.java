package xyz.nextalone.nagram.hgram;

import org.telegram.messenger.MessageObject;
import tw.nekomimi.nekogram.NekoConfig;

/** Single decision point for hiding Telegram-sponsored messages. */
public final class HgramAdsFilter {

    private HgramAdsFilter() {
    }

    public static boolean shouldHide(MessageObject message) {
        if (message == null || message.messageOwner == null) {
            return false;
        }
        return shouldHide(message.messageOwner.hide, message.isSponsored(),
                NekoConfig.hideSponsoredMessage.Bool());
    }

    /** Pure form used by unit tests; ordinary channel ads are intentionally not included. */
    public static boolean shouldHide(boolean ownerHide, boolean sponsored, boolean hideSponsoredEnabled) {
        return ownerHide || (sponsored && hideSponsoredEnabled);
    }

    public static boolean isHideSponsoredEnabled() {
        return NekoConfig.hideSponsoredMessage.Bool();
    }
}
