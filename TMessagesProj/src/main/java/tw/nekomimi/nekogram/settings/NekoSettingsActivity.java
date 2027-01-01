package tw.nekomimi.nekogram.settings;

import static tw.nekomimi.nekogram.utils.UpdateUtil.channelUsername;
import static tw.nekomimi.nekogram.utils.UpdateUtil.channelUsernameTips;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.DocumentSelectActivity;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import kotlin.Unit;
import kotlin.text.StringsKt;
import tw.nekomimi.nekogram.DatacenterActivity;
import tw.nekomimi.nekogram.helpers.AppRestartHelper;
import tw.nekomimi.nekogram.helpers.CloudSettingsHelper;
import tw.nekomimi.nekogram.helpers.PasscodeHelper;
import tw.nekomimi.nekogram.ui.BottomBuilder;
import tw.nekomimi.nekogram.utils.AlertUtil;
import tw.nekomimi.nekogram.utils.EnvUtil;
import tw.nekomimi.nekogram.utils.FileUtil;
import tw.nekomimi.nekogram.utils.GsonUtil;
import tw.nekomimi.nekogram.utils.ShareUtil;
import xyz.nextalone.nagram.NkmrConfig;
import xyz.nextalone.nagram.helper.BackupFileHelper;
import xyz.nextalone.nagram.helper.HomeBottomBarItemId;
import xyz.nextalone.nagram.helper.HomeLayoutConfig;
import xyz.nextalone.nagram.network.NetworkLogActivity;

public class NekoSettingsActivity extends BaseNekoSettingsActivity {

    private static final Set<String> EXCLUDED_NKMR_CONFIG_KEYS = new HashSet<>(Arrays.asList(
            "ExtendedFeatureUnlockedToken",
            "ShowHiddenFeature"
    ));

    private int categoriesRow;
    private int generalRow;
    private int homeLayoutRow;
    private int accountRow;
    private int chatRow;
    private int passcodeRow;
    private int experimentRow;
    private int debugRow;
    private int hgramRow;
    private int categories2Row;
    private int accessRow;
    private int accessEndRow;
    private int advancedRow;
    private int advancedEndRow;

    private int aboutRow;
    private int channelRow;
    private int channelTipsRow;
    private int sourceCodeRow;
    private int translationRow;
    private int datacenterRow;
    private int networkLogRow;
    private int about2Row;

    private int settingsRow;
    private int importSettingsRow;
    private int exportSettingsRow;
    private int resetSettingsRow;
    private int settings2Row;

    @Override
    public View createView(Context context) {
        View fragmentView = super.createView(context);

        var syncItem = simpleActionBar.createMenu().addItem(0, R.drawable.cloud_sync);
        syncItem.setContentDescription(LocaleController.getString(R.string.CloudConfig));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == 0) {
                    CloudSettingsHelper.getInstance().showDialog(NekoSettingsActivity.this);
                }
            }
        });

        return fragmentView;
    }

    @Override
    protected void onItemClick(View view, int position, float x, float y) {
        if (position == generalRow) {
            presentFragment(new NekoGeneralSettingsActivity());
        } else if (position == homeLayoutRow) {
            presentFragment(new HomeLayoutSettingsActivity());
        } else if (position == accountRow) {
            presentFragment(new NekoAccountSettingsActivity());
        } else if (position == chatRow) {
            presentFragment(new NekoChatSettingsActivity());
        } else if (position == passcodeRow) {
            presentFragment(new NekoPasscodeSettingsActivity());
        } else if (position == experimentRow) {
            presentFragment(new NekoExperimentalSettingsActivity());
        } else if (position == debugRow) {
            presentFragment(new NekoDebugSettingsActivity());
        } else if (position == hgramRow) {
            presentFragment(new HgramSettingsActivity());
        } else if (position == channelRow) {
            getMessagesController().openByUserName(channelUsername, this, 1);
        } else if (position == channelTipsRow) {
            getMessagesController().openByUserName(channelUsernameTips, this, 1);
        } else if (position == sourceCodeRow) {
            Browser.openUrl(getParentActivity(), "https://github.com/NextAlone/Nagram");
        } else if (position == translationRow) {
            Browser.openUrl(getParentActivity(), "https://xtaolabs.crowdin.com/nagram");
        } else if (position == datacenterRow) {
            presentFragment(new DatacenterActivity(0));
        } else if (position == networkLogRow) {
            presentFragment(new NetworkLogActivity());
        }  else if (position == importSettingsRow) {
            DocumentSelectActivity activity = getDocumentSelectActivity(getParentActivity());
            presentFragment(activity);
        } else if (position == resetSettingsRow) {
            AlertUtil.showConfirm(getParentActivity(),
                    LocaleController.getString(R.string.NSettingsResetAlert),
                    R.drawable.msg_reset,
                    LocaleController.getString(R.string.Reset),
                    true,
                    () -> {
                        ApplicationLoader.applicationContext.getSharedPreferences("nekocloud", Activity.MODE_PRIVATE).edit().clear().commit();
                        ApplicationLoader.applicationContext.getSharedPreferences("nekox_config", Activity.MODE_PRIVATE).edit().clear().commit();
                        NkmrConfig.clear();
                        AppRestartHelper.triggerRebirth();
                    });
        } else if (position == exportSettingsRow) {
            backupSettings();
        }
    }

    @Override
    protected BaseListAdapter createAdapter(Context context) {
        return new ListAdapter(context);
    }

    @Override
    protected String getActionBarTitle() {
        return LocaleController.getString(R.string.N_Config);
    }

    @Override
    protected String getKey() {
        return "about";
    }

    @Override
    public void onResume() {
        if ((passcodeRow == -1) != PasscodeHelper.isSettingsHidden()) updateRows();
        super.onResume();
    }

    @Override
    protected void updateRows() {
        super.updateRows();
        rowMapReverse.clear();

        categoriesRow = addRow("categories");
        hgramRow = addRow("hgram");
        generalRow = addRow("general");
        homeLayoutRow = addRow("home_layout");
        chatRow = addRow("chat");
        categories2Row = addRow();

        accessRow = addRow("access");
        accountRow = addRow("account");
        if (!PasscodeHelper.isSettingsHidden()) {
            passcodeRow = addRow("passcode");
        } else {
            passcodeRow = -1;
        }
        accessEndRow = addRow();

        advancedRow = addRow("advanced");
        experimentRow = addRow("experiment");
        debugRow = addRow("debug");
        datacenterRow = addRow("datacenter");
        networkLogRow = addRow("networkLog");
        advancedEndRow = addRow();

        aboutRow = addRow("about");
        channelRow = addRow("channel");
        channelTipsRow = addRow("channelTips");
        sourceCodeRow = addRow("sourceCode");
        translationRow = addRow("translation");
        about2Row = addRow();

        settingsRow = addRow("settings");
        importSettingsRow = addRow("importSettings");
        exportSettingsRow = addRow("exportSettings");
        resetSettingsRow = addRow("resetSettings");
        settings2Row = addRow();
    }

    private String homeTabs() {
        ArrayList<String> labels = new ArrayList<>();
        for (HomeBottomBarItemId item : HomeLayoutConfig.load().effectiveVisibleItems(
                getMessagesController().newsFeedAllowed(), getMessagesController().callsTabShown())) {
            int name = switch (item) {
                case NEWS -> R.string.NewsTitle;
                case CHATS -> R.string.MainTabsChats;
                case CONTACTS -> R.string.MainTabsContacts;
                case SETTINGS -> R.string.Settings;
                case CALLS -> R.string.MainTabsCalls;
                case PROFILE -> R.string.MainTabsProfile;
            };
            labels.add(LocaleController.getString(name));
        }
        return labels.isEmpty() ? LocaleController.getString(R.string.HomeLayoutEmptyBottom)
                : TextUtils.join("  ·  ", labels);
    }

    private class ListAdapter extends BaseListAdapter {

        public ListAdapter(Context context) {
            super(context);
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            if (type == TYPE_SETTINGS) {
                return new RecyclerListView.Holder(new SettingsItemCell(mContext, getResourceProvider(), false));
            }
            return super.onCreateViewHolder(parent, type);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position, boolean partial, boolean divider) {
            if (holder.itemView instanceof HeaderCell header) {
                int title = position == categoriesRow ? R.string.NSettingsPersonalization
                        : position == accessRow ? R.string.NSettingsAccess
                        : position == advancedRow ? R.string.NSettingsAdvanced
                        : position == aboutRow ? R.string.About : R.string.NSettingsManage;
                header.setText(LocaleController.getString(title));
                return;
            }
            SettingsItemCell cell = (SettingsItemCell) holder.itemView;
            int title;
            int icon;
            int color = Theme.key_avatar_backgroundBlue;
            String subtitle = null;
            if (position == hgramRow) {
                title = R.string.HgramSettingsTitle;
                icon = R.drawable.settings_gram_24;
                subtitle = LocaleController.getString(R.string.NSettingsHgramInfo);
            } else if (position == generalRow) {
                title = R.string.General;
                icon = R.drawable.msg_settings;
                color = Theme.key_avatar_backgroundViolet;
                subtitle = LocaleController.getString(R.string.NSettingsGeneralInfo);
            } else if (position == homeLayoutRow) {
                title = R.string.HomeLayout;
                icon = R.drawable.msg_home;
                color = Theme.key_avatar_backgroundGreen;
                subtitle = homeTabs();
            } else if (position == chatRow) {
                title = R.string.Chat;
                icon = R.drawable.msg_discussion;
                color = Theme.key_avatar_backgroundOrange;
                subtitle = LocaleController.getString(R.string.NSettingsChatInfo);
            } else if (position == accountRow) {
                title = R.string.Account;
                icon = R.drawable.msg_contact;
                subtitle = LocaleController.getString(R.string.DeleteAccount);
            } else if (position == passcodeRow) {
                title = R.string.PasscodeNeko;
                icon = R.drawable.msg_secret;
                color = Theme.key_avatar_backgroundGreen;
            } else if (position == experimentRow) {
                title = R.string.Experiment;
                icon = R.drawable.msg_fave;
                color = Theme.key_avatar_backgroundViolet;
            } else if (position == debugRow) {
                title = R.string.DebugMenu;
                icon = R.drawable.msg_info;
                color = Theme.key_avatar_backgroundOrange;
            } else if (position == datacenterRow) {
                title = R.string.DatacenterStatus;
                icon = R.drawable.msg_stats;
            } else if (position == networkLogRow) {
                title = R.string.NetworkLog;
                icon = R.drawable.msg_log;
            } else if (position == channelRow || position == channelTipsRow) {
                title = position == channelRow ? R.string.OfficialChannel : R.string.TipsChannel;
                icon = position == channelRow ? R.drawable.msg_channel : R.drawable.msg_help;
                subtitle = "@" + (position == channelRow ? channelUsername : channelUsernameTips);
            } else if (position == sourceCodeRow) {
                title = R.string.SourceCode;
                icon = R.drawable.msg_link;
            } else if (position == translationRow) {
                title = R.string.TransSite;
                icon = R.drawable.msg_translate;
            } else if (position == importSettingsRow) {
                title = R.string.ImportSettings;
                icon = R.drawable.msg_download;
            } else if (position == exportSettingsRow) {
                title = R.string.BackupSettings;
                icon = R.drawable.msg_share;
            } else if (position == resetSettingsRow) {
                title = R.string.ResetSettings;
                icon = R.drawable.msg_reset;
                color = Theme.key_text_RedRegular;
            } else {
                return;
            }
            cell.bind(LocaleController.getString(title), subtitle, icon, color, divider);
            cell.setLongActionAvailable(rowMapReverse.containsKey(position));
            if (position == homeLayoutRow) cell.showTabPreview();
        }

        @Override
        public int getItemViewType(int position) {
            if (position == categories2Row || position == about2Row || position == settings2Row
                    || position == accessEndRow || position == advancedEndRow) {
                return TYPE_SHADOW;
            } else if (position == categoriesRow || position == aboutRow || position == settingsRow
                    || position == accessRow || position == advancedRow) {
                return TYPE_HEADER;
            }
            return TYPE_SETTINGS;
        }
    }

    private void backupSettings() {
        Activity parentActivity = getParentActivity();
        if (parentActivity == null) {
            return;
        }
        BottomBuilder builder = new BottomBuilder(parentActivity);
        builder.addTitle(LocaleController.getString(R.string.BackupSettings), true);

        CheckBoxCell backupThemeCell = builder.addCheckBoxItem(
                LocaleController.getString(R.string.BackupThemeData),
                true,
                "",
                null
        );

        builder.addCancelButton();
        builder.addOkButton((it) -> {
            exportSettings(backupThemeCell.isChecked());
            return Unit.INSTANCE;
        });

        builder.show();
    }

    private void exportSettings(boolean backupThemeData) {
        try {
            DateFormat formatter = DateFormat.getDateTimeInstance();
            File cacheFile = new File(EnvUtil.getShareCachePath(), formatter.format(new Date()) + BackupFileHelper.SETTINGS_SUFFIX);
            FileUtil.writeUtf8String(backupSettingsJson(4, backupThemeData), cacheFile);
            ShareUtil.shareFile(getParentActivity(), cacheFile);
        } catch (JSONException e) {
            AlertUtil.showSimpleAlert(getParentActivity(), e);
        }
    }

    public static String backupSettingsJson() throws JSONException {
        return backupSettingsJson(4, true);
    }

    public static String backupSettingsJson(int indentSpaces) throws JSONException {
        return backupSettingsJson(indentSpaces, true);
    }

    public static String backupSettingsJson(int indentSpaces, boolean backupThemeData) throws JSONException {

        JSONObject configJson = new JSONObject();

        ArrayList<String> userconfig = new ArrayList<>();
        userconfig.add("saveIncomingPhotos");
        userconfig.add("passcodeHash");
        userconfig.add("passcodeType");
        userconfig.add("passcodeHash");
        userconfig.add("autoLockIn");
        userconfig.add("useFingerprint");
        spToJSON("userconfing", configJson, userconfig::contains);

        ArrayList<String> mainconfig = new ArrayList<>();
        mainconfig.add("saveToGallery");
        mainconfig.add("autoplayGifs");
        mainconfig.add("autoplayVideo");
        mainconfig.add("mapPreviewType");
        mainconfig.add("raiseToSpeak");
        mainconfig.add("customTabs");
        mainconfig.add("directShare");
        mainconfig.add("shuffleMusic");
        mainconfig.add("playOrderReversed");
        mainconfig.add("inappCamera");
        mainconfig.add("repeatMode");
        mainconfig.add("fontSize");
        mainconfig.add("bubbleRadius");
        mainconfig.add("ivFontSize");
        mainconfig.add("allowBigEmoji");
        mainconfig.add("streamMedia");
        mainconfig.add("saveStreamMedia");
        mainconfig.add("smoothKeyboard");
        mainconfig.add("pauseMusicOnRecord");
        mainconfig.add("streamAllVideo");
        mainconfig.add("streamMkv");
        mainconfig.add("suggestStickers");
        mainconfig.add("sortContactsByName");
        mainconfig.add("sortFilesByName");
        mainconfig.add("noSoundHintShowed");
        mainconfig.add("directShareHash");
        mainconfig.add("useThreeLinesLayout");
        mainconfig.add("archiveHidden");
        mainconfig.add("distanceSystemType");
        mainconfig.add("loopStickers");
        mainconfig.add("keepMedia");
        mainconfig.add("noStatusBar");
        mainconfig.add("lastKeepMediaCheckTime");
        mainconfig.add("searchMessagesAsListHintShows");
        mainconfig.add("searchMessagesAsListUsed");
        mainconfig.add("stickersReorderingHintUsed");
        mainconfig.add("textSelectionHintShows");
        mainconfig.add("scheduledOrNoSoundHintShows");
        mainconfig.add("lockRecordAudioVideoHint");
        mainconfig.add("disableVoiceAudioEffects");
        mainconfig.add("chatSwipeAction");

        if (backupThemeData) {
            mainconfig.add("theme");
            mainconfig.add("selectedAutoNightType");
            mainconfig.add("autoNightScheduleByLocation");
            mainconfig.add("autoNightBrighnessThreshold");
            mainconfig.add("autoNightDayStartTime");
            mainconfig.add("autoNightDayEndTime");
            mainconfig.add("autoNightSunriseTime");
            mainconfig.add("autoNightCityName");
            mainconfig.add("autoNightSunsetTime");
            mainconfig.add("autoNightLocationLatitude3");
            mainconfig.add("autoNightLocationLongitude3");
            mainconfig.add("autoNightLastSunCheckDay");
        }

        mainconfig.add("lang_code");

        spToJSON("mainconfig", configJson, mainconfig::contains);
        if (backupThemeData) {
            spToJSON("themeconfig", configJson, null);
        }

        spToJSON("nkmrcfg", configJson, key -> shouldTransferPreference("nkmrcfg", key));
        spToJSON("nekodialogconfig", configJson, null);

        return indentSpaces > 0 ? configJson.toString(indentSpaces) : configJson.toString();
    }

    private static void spToJSON(String sp, JSONObject object, Function<String, Boolean> filter) throws JSONException {
        SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences(sp, Activity.MODE_PRIVATE);
        JSONObject jsonConfig = new JSONObject();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            String key = entry.getKey();
            if (filter != null && !filter.apply(key)) continue;
            if (entry.getValue() instanceof Long) {
                key = key + "_long";
            } else if (entry.getValue() instanceof Float) {
                key = key + "_float";
            }
            jsonConfig.put(key, entry.getValue());
        }
        object.put(sp, jsonConfig);
    }

    private static boolean shouldTransferPreference(String preferencesName, String key) {
        return !"nkmrcfg".equals(preferencesName) || !EXCLUDED_NKMR_CONFIG_KEYS.contains(key);
    }

    private DocumentSelectActivity getDocumentSelectActivity(Activity parent) {
        DocumentSelectActivity fragment = new DocumentSelectActivity(false);
        fragment.setMaxSelectedFiles(1);
        fragment.setAllowPhoto(false);
        fragment.setDelegate(new DocumentSelectActivity.DocumentSelectActivityDelegate() {
            @Override
            public void didSelectFiles(DocumentSelectActivity activity, ArrayList<String> files, String caption, boolean notify, int scheduleDate) {
                activity.finishFragment();
                importSettings(parent, new File(files.get(0)));
            }

            @Override
            public void didSelectPhotos(ArrayList<SendMessagesHelper.SendingMediaInfo> photos, boolean notify, int scheduleDate) {
            }

            @Override
            public void startDocumentSelectActivity() {
            }
        });
        return fragment;
    }

    public static void importSettings(Context context, File settingsFile) {

        AlertUtil.showConfirm(context,
                LocaleController.getString(R.string.ImportSettingsAlert),
                R.drawable.baseline_security_24,
                LocaleController.getString(R.string.Import),
                true,
                () -> importSettingsConfirmed(context, settingsFile));

    }

    public static void importSettingsConfirmed(Context context, File settingsFile) {

        try {
            JsonObject configJson = GsonUtil.toJsonObject(FileUtil.readUtf8String(settingsFile));
            importSettings(configJson);

            AlertDialog restart = new AlertDialog(context, 0);
            restart.setTitle(LocaleController.getString(R.string.NekoX));
            restart.setMessage(LocaleController.getString(R.string.RestartAppToTakeEffect));
            restart.setPositiveButton(LocaleController.getString(R.string.OK), (__, ___) -> AppRestartHelper.triggerRebirth());
            restart.asSettingsSheet().show();
        } catch (Exception e) {
            AlertUtil.showSimpleAlert(context, e);
        }

    }

    public static void importSettings(JsonObject configJson) throws JSONException {
        for (Map.Entry<String, JsonElement> element : configJson.entrySet()) {
            String preferencesName = element.getKey();
            SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences(preferencesName, Activity.MODE_PRIVATE);
            SharedPreferences.Editor editor = preferences.edit();
            for (Map.Entry<String, JsonElement> config : ((JsonObject) element.getValue()).entrySet()) {
                String key = config.getKey();
                String preferenceKey = key;
                if (preferenceKey.endsWith("_long")) {
                    preferenceKey = StringsKt.substringBeforeLast(preferenceKey, "_long", preferenceKey);
                } else if (preferenceKey.endsWith("_float")) {
                    preferenceKey = StringsKt.substringBeforeLast(preferenceKey, "_float", preferenceKey);
                }
                if (!shouldTransferPreference(preferencesName, preferenceKey)) {
                    continue;
                }
                JsonPrimitive value = (JsonPrimitive) config.getValue();
                if (value.isBoolean()) {
                    editor.putBoolean(key, value.getAsBoolean());
                } else if (value.isNumber()) {
                    boolean isLong = false;
                    boolean isFloat = false;
                    if (key.endsWith("_long")) {
                        key = StringsKt.substringBeforeLast(key, "_long", key);
                        isLong = true;
                    } else if (key.endsWith("_float")) {
                        key = StringsKt.substringBeforeLast(key, "_float", key);
                        isFloat = true;
                    }
                    if (isLong) {
                        editor.putLong(key, value.getAsLong());
                    } else if (isFloat) {
                        editor.putFloat(key, value.getAsFloat());
                    } else {
                        editor.putInt(key, value.getAsInt());
                    }
                } else {
                    editor.putString(key, value.getAsString());
                }
            }
            editor.commit();
        }
        NkmrConfig.compact();
    }
}
