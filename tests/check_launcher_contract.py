"""Check dexdump output using the Bluetooth class selected for this APK by FirmwareTest."""
import sys

if len(sys.argv) != 2:
    sys.exit("Usage: dexdump WT_NewLauncher.apk | python3 tests/check_launcher_contract.py '<Bluetooth class>'")
bluetooth = "enums/" + sys.argv[1]
ui = "Lcom/tinnove/miniapp/ui/ue/weather/"
beans = "Lcom/tinnove/miniapp/libs/bean/"
weather = beans + "Weather;"
card = ui + "WeatherCardUE;"
binding = ui + "WeatherCardBindingCustom;"
permission = "Lcom/openos/permission/PermissionManager;"
string = "Ljava/lang/String;"
view = "Landroid/view/View;"
skin = "Lcom/openos/skin/WTSkinManager;"
info = "Lcom/openos/skin/info/SkinInfo;"
required = {
    (skin, "get", "()" + skin),
    (skin, "getDrawable", "(I)Landroid/graphics/drawable/Drawable;"),
    (skin, "getColor", "(I)I"),
    (skin, "getCurrentSkinInfo", "()" + info),
    (info, "getSkinParams", "()Landroid/os/Bundle;"),
    ("Lcom/tinnove/servicecard/IServiceCard;", "onSkinChange", f"({skin})V"),
    ("Lcom/tinnove/servicecard/IServicePreviewCard;", "applyTheme", f"({skin})V"),
    (card, "fetchData", "()V"),
    (card, "fetchDataByLocal", "()V"),
    (card, "onViewAttachedToWindow", f"({view})V"),
    (card, "setCurrentWeather", f"({weather})V"),
    (binding, "getNoDataView", "()" + view),
    (binding, "getNoLocationView", "()" + view),
    (card, "setWeatherUI", f"({weather})V"),
    (card, "putWeatherData", f"({weather})V"),
    (card, "onViewDetachedFromWindow", f"({view})V"),
    (card, "getBinding", "()" + binding),
    (binding, "getWeatherView", "()" + view),
    (permission, "hasPermission", "(I)Z"),
    (permission, "getInstance", "()" + permission),
    (weather, "<init>", "(" + string * 2 + "I" + string * 17 + "Ljava/util/List;" + string + ")V"),
}
base = "Lcom/tinnove/mediacenter/cards/"
pkg = base + "enums/PKG;"
row = base + "ui/SourceUiState;"
model = base + "model/SourceModel;"
panel = base + "widget/media/BaseMediaPanel;"
sources = base + "widget/source/BaseSourcePanel;"
binding_type = "Landroidx/viewbinding/ViewBinding;"
continuation = "Lkotlin/coroutines/Continuation;"
compat = "Landroid/support/v4/media/"
wrapper = "repos/MediaSessionScopeWrapper"
callback = wrapper + "$generateSourceModel$callback$1"
controller = compat + "session/MediaControllerCompat;"
status = compat + "session/PlaybackStateCompat;"
metadata = compat + "MediaMetadataCompat;"
methods = [
    (wrapper, "getHandler", "()Landroid/os/Handler;"),
    (callback, "this$0", base + wrapper + ";"),
    (callback, "$pkgName", string),
    (callback, "$this_generateSourceModel", controller),
    (callback, "doAfterRegister", "()V"),
    (callback, "dispose", "()V"),
    (callback, "startUpdateProgress", "()V"),
    (callback, "onPlaybackStateChanged", f"({status})V"),
    (callback, "onMetadataChanged", f"({metadata})V"),
    ("util/GlobalContext", "get", "()Landroid/content/Context;"),
    ("enums/PKG$DEFAULT", "INSTANCE", base + "enums/PKG$DEFAULT;"),
    ("enums/PKG$DEFAULT_OTHER", "INSTANCE", base + "enums/PKG$DEFAULT_OTHER;"),
    ("enums/PKG$OTHER", "<init>", f"({string})V"),
    ("enums/PKG", "getPackageName", "()" + string),
    ("ui/CardViewModel", "INSTANCE", base + "ui/CardViewModel;"),
    ("ui/CardViewModel", "getCardUiState", "()Lkotlinx/coroutines/flow/StateFlow;"),
    ("ui/CardUiState", "getSourceStateList", "()Ljava/util/List;"),
    ("ui/CardUiState", "getSourceModel", "()" + model),
    ("model/SourceModel", "getPkg", "()" + pkg),
    ("model/SourceModel", "getExtra", "()Ljava/lang/Object;"),
    ("view/LifecycleConstraintLayout", "dispatchTouchEvent", "(Landroid/view/MotionEvent;)Z"),
    ("widget/media/BaseMediaPanel", "getMediaNextButton", "()Lwtcl/lib/widget/WTButton;"),
    ("widget/media/BaseMediaPanel", "getMediaPreButton", "()Lwtcl/lib/widget/WTButton;"),
    ("model/SourceModel", "getHasData", "()Z"),
    ("model/MediaModel", "getState", "()I"),
    ("ui/SourceUiState", "<init>", f"({pkg}ZZZ)V"),
    ("ui/SourceUiState", "getPkg", "()" + pkg),
    ("ui/UiAction$ActiveSourceAction", "getPkg", "()" + pkg),
    ("ui/AbsViewModel", "doAction", f"({base}ui/UiAction;{continuation})Ljava/lang/Object;"),
    ("widget/media/BaseMediaPanel", "getMediaToggleButton", "()Lwtcl/lib/widget/WTButton;"),
    ("widget/media/BaseMediaPanel", "onClick", f"({view})V"),
    ("widget/media/BaseMediaPanel", "binding", binding_type),
    ("widget/media/BaseMediaPanel", "getMediaSourceIcon", f"({binding_type})Landroid/widget/ImageView;"),
    ("widget/media/BaseMediaPanel$listenSourceIcon$1$2", "this$0", panel),
    ("widget/media/BaseMediaPanel$listenSourceIcon$1$2", "emit", f"(Lkotlin/Pair;{continuation})Ljava/lang/Object;"),
    ("widget/media/BaseMediaPanel$listenMediaEnabled$1$3", "this$0", panel),
    ("widget/media/BaseMediaPanel$listenMediaEnabled$1$3", "emit", f"(Z{continuation})Ljava/lang/Object;"),
    ("widget/source/BaseSourcePanel$createSourceAdapter$2", "this$0", sources),
    ("widget/source/BaseSourcePanel$createSourceAdapter$2", "invoke", f"({binding_type}{row})V"),
    ("widget/source/BaseSourcePanel", "getItemSourceName", f"({binding_type}){base}widget/ThemeTextView;"),
    ("widget/source/BaseSourcePanel", "getItemSourceIcon", f"({binding_type})Landroid/widget/ImageView;"),
    ("enums/PKG", "getSourceType", "()I"),
    ("enums/PKG", "Companion", base + "enums/PKG$Companion;"),
    ("enums/PKG$Companion", "values", "()[" + pkg),
    (bluetooth, "INSTANCE", base + bluetooth + ";"),
    ("repos/GlobalRepo", "INSTANCE", base + "repos/GlobalRepo;"),
    ("repos/GlobalRepo", "active", f"({pkg})V"),
    ("repos/GlobalRepo", "getActivePkg", "()Lkotlinx/coroutines/flow/StateFlow;"),
    ("ui/UiAction$ActiveSourceAction", "getEnable", "()Z"),
    ("widget/media/BaseMediaPanel", "getMediaCover", f"({binding_type}){base}widget/ThemeImageView;"),
    ("widget/media/BaseMediaPanel$listenAlbumPath$1$3", "this$0", panel),
    ("widget/media/BaseMediaPanel$listenAlbumPath$1$3", "emit", f"(Lkotlin/Pair;{continuation})Ljava/lang/Object;"),
    ("util/GlideUtilKt", "load", f"(Landroid/widget/ImageView;Ljava/lang/Object;Ljava/util/List;{base}util/WtRequestListener;)V"),
    ("util/WtRequestListener", "onSuccess", "(Ljava/lang/Object;)V"),
    ("util/WtRequestListener", "onFailed", "(Ljava/lang/Object;)V"),
    ("repos/MediaSessionScopeWrapper", "<init>", "(Lkotlinx/coroutines/channels/ProducerScope;)V"),
    ("repos/MediaSessionScopeWrapper", "sessionWhiteList", "[" + string),
    ("repos/MediaSessionScopeWrapper", "sessionPKGs", "[" + pkg),
    ("repos/MediaSessionScopeWrapper", "fillAwakePkgList", "()V"),
    ("repos/MediaSessionScopeWrapper", "generateMediaModel",
     f"({compat}session/MediaControllerCompat;{compat}MediaMetadataCompat;"
     f"{compat}session/PlaybackStateCompat;Landroid/os/Bundle;{string}){base}model/MediaModel;"),
]
required.update({
    ("Lkotlinx/coroutines/flow/StateFlow;", "getValue", "()Ljava/lang/Object;"),
    (controller, "getPackageName", "()" + string),
    (controller, "getMediaController", "()Ljava/lang/Object;"),
    (controller, "getPlaybackState", "()" + status),
    (controller, "getMetadata", "()" + metadata),
    (status, "getState", "()I"),
    (metadata, "getString", f"({string}){string}"),
})
required.update((base + cls + ";", member, signature) for cls, member, signature in methods)
area = "Lcom/tinnove/outgoingcard/sdk/business/ServiceAreaCard/"
entity = "Lcom/tinnove/servicecard/CardEntity;"
live = "Lcom/tinnove/servicecard/IServiceCard;"
preview = "Lcom/tinnove/servicecard/IServicePreviewCard;"
manager = "Lcom/tinnove/servicearea/DynamicManager;"
preview_cache = "Lcom/tinnove/servicearea/vertical/adapter/EditCardPreviewCache;"
prefs = "Lcom/tinnove/comlib/utils/SharedPreferencesUtil;"
gson = "Lcom/tinnove/comlib/utils/GsonUtils;"
required.update({
    ("Lcom/tinnove/comlib/BaseApp;", "getApp", "()Landroid/content/Context;"),
    (prefs, "sSharedPrefrences", "Landroid/content/SharedPreferences;"),
    (prefs, "putDataApply", f"({string}Ljava/lang/Object;)Z"),
    (gson, "strToList", f"({string}Ljava/lang/Class;)Ljava/util/List;"),
    (gson, "listToStr", f"(Ljava/util/List;Ljava/lang/Class;){string}"),
    (manager, "isDynamicEdit", "Z"),
    (manager, "mAllCards", "Ljava/util/List;"),
    (manager, "mDisplayCards", "Ljava/util/List;"),
    (manager, "mServiceCardMap", "Ljava/util/Map;"),
    (manager, "loadCardMap", "()V"),
    (manager, "createCard", f"({string}Landroid/os/Bundle;){live}"),
    (manager, "updateCards", "()V"),
    (manager, "cancelEdit", "()V"),
    (live, "rootView", "()" + view),
    ("Lcom/tinnove/servicearea/vertical/DynamicView;", "longPress",
     "(Landroidx/recyclerview/widget/RecyclerView$ViewHolder;)V"),
    (preview, "rootView", f"(Landroid/view/LayoutInflater;Landroid/view/ViewGroup;){view}"),
    (preview_cache, "getPreviewCard", f"(Landroid/content/Context;{string}){preview}"),
    (preview_cache, "mPreviewCardEntities", "Ljava/util/HashMap;"),
    (preview_cache, "mPreviewCardViews", "Ljava/util/HashMap;"),
    (entity, "getClassName", "()" + string),
    (entity, "getPriority", "()I"),
    (entity, "setDisplayed", "(Z)V"),
    ("Lcom/tinnove/servicearea/DynamicManager;", "swapGuideItemTops", "(Z)V"),
    ("Lcom/tinnove/servicearea/DynamicManager;", "skinChangeCards", "()V"),
    (area + "base/BaseSearchCardView;", "onClick", f"({view})V"),
    (area + "SearchCard/SearchCardView;", "<init>", "(Landroid/content/Context;)V"),
    (area + "TBTCard/view/StateCardView;", "<init>", "(Landroid/content/Context;)V"),
})
for button in ("search_tv", "img_home", "img_folder", "img_address"):
    required.add(("Lcom/tinnove/outgoingcard/sdk/R$id;", button, "I"))
owners = {entry[0] for entry in required}
checks = len(required)
owner = name = None
for line in sys.stdin:
    if line.startswith("  Class descriptor"):
        owner = line.split("'")[1]
        name = None
    elif owner in owners:
        if line.startswith("      name "):
            name = line.split("'")[1]
        elif line.startswith("      type "):
            required.discard((owner, name, line.split("'")[1]))
if required:
    sys.exit(f"Missing launcher members {required}")
print(f"Launcher DEX contract passed: {checks} signatures, {bluetooth}")
