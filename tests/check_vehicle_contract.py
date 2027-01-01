"""Read-only contract check against dexdump -d output from the pinned native APKs.
Usage: python check_vehicle_contract.py vehicle.dis
"""
import re
import sys
from pathlib import Path

texts = [Path(p).read_text(errors="replace") for p in sys.argv[1:]]
assert len(texts) == 1
checks = 0


def cls(descriptor):
    for text in texts:
        match = re.search(r"Class descriptor\s+: '" + re.escape(descriptor) + "'", text)
        if match:
            a = text.rfind("Class #", 0, match.start())
            b = text.find("Class #", match.end())
            return text[a:b if b >= 0 else None]
    raise AssertionError("Missing native class: " + descriptor)


def require(descriptor, name, signature):
    global checks
    pattern = r"name\s+: '" + re.escape(name) + r"'\n\s+type\s+: '" + re.escape(signature) + "'"
    assert re.search(pattern, cls(descriptor)), (descriptor, name, signature)
    checks += 1


car = "Lcom/openos/virtualcar/VirtualCar;"
require(car, "createVirtualCar", "()" + car)
require(car, "getVirtualCarManager", "(Ljava/lang/String;)Lcom/openos/virtualcar/VirtualCarManagerBase;")
properties = "Lcom/openos/virtualcar/VirtualCarPropertyManager;"
listener = "Lcom/openos/virtualcar/VirtualCarPropertyCallBack;"
require(properties, "getValue", "(II)Ljava/lang/Object;")
for method in ("register", "unRegister"):
    require(properties, method, "([I" + listener + ")V")
require(listener, "onCallBack", "(Lcom/openos/virtualcar/entity/VirtualCarValue;)V")
assert "INTERFACE" in cls(listener)

vehicle = "Lcom/wt/vehiclecenter/"
require(vehicle + "VehicleCenterApplication;", "onCreate", "()V")
sound = vehicle + "vehiclesetting/sound/views/SoundSystemSettingFragment;"
require(sound, "launchSoundEffect", "(Ljava/lang/String;)V")
sound_ui = cls(sound)
for value in ("com.autopai.smart.sound.effect.main_activity", "bundle_key_tab", "tab_effect",
              "task_display_area", "area_left", "start_by_app"):
    assert f'"{value}"' in sound_ui, f"Missing sound effects argument: {value}"

energy = vehicle + "vehiclesetting/energy/"
ev = cls(energy + "views/JourneyEvSubView;")
formatter = energy + "JourneyDataFormatUtil;"
for method in ("getDistanceValue", "getJourneySpeedValueText", "getReevElectricValue", "setJourneyTimeValue"):
    require(formatter, method, "(I)Ljava/lang/String;")
    assert formatter + "." + method + ":" in ev
# JourneyEvSubView also uses the shared electric formatter whose name mentions REEV.
format_code = cls(formatter)
assert "#float 0.1" in format_code and "#int 200" in format_code and "electricCalValue" in format_code
assert "getThisElectric:" in ev and "getThisEnergyDistance:" in ev

binding = vehicle + "vehiclesetting/databinding/ViewholderTitleContentLayoutBinding;"
require(binding, "inflate", "(Landroid/view/LayoutInflater;)" + binding)
require(vehicle + "vehiclesetting/carbody/views/RainWipersSubView;", "<init>", "(" + binding + ")V")
require(vehicle + "vehiclesetting/carbody/views/RainWipersSubView;", "autoWiperSensitivity", vehicle + "vehiclesetting/common/view/TitleWithCapsuleViewForFunction;")
require(vehicle + "vehiclesetting/carbody/viewmodels/CarBodyElseViewModel;", "<init>", "()V")
require(vehicle + "common/base/BaseSubViewOfPage;", "init", "(" + vehicle + "common/arc/IPageViewContainer;Landroidx/fragment/app/FragmentManager;)V")
require(vehicle + "common/view/TitleNavigationBarItem;", "getCapsuleView", "()" + vehicle + "common/view/VehNavigationBarView;")
require(vehicle + "common/view/TitleNavigationBarItem;", "getSelectedItem", "()I")
require(vehicle + "common/view/VehNavigationBarView;", "isUnable", "Z")
require("Landroidx/lifecycle/ViewModelStore;", "put", "(Ljava/lang/String;Landroidx/lifecycle/ViewModel;)V")
require("Landroidx/lifecycle/LifecycleRegistry;", "<init>", "(Landroidx/lifecycle/LifecycleOwner;)V")
model = cls(vehicle + "vehiclesetting/carbody/models/CarBodyElseModel;")
assert "rsub-int/lit8" in model and "vc_alias_wiper_sensitivity" in model
listener = cls(vehicle + "vehiclesetting/carbody/views/RainWipersSubView$createViewForFunction$1$1;")
assert ".setBodySettingCapsuleValue:" in listener
require(vehicle + "common/view/TitleSwitcherItem;", "getSwitcher", "()" + vehicle + "common/view/VehSwitch;")
require(vehicle + "common/view/VehSwitch;", "onTouchEvent", "(Landroid/view/MotionEvent;)Z")
require(vehicle + "common/arc/BaseModel;", "getVirtualCarValue", "(Ljava/lang/String;Ljava/lang/Object;)Ljava/lang/Object;")
security = vehicle + "vehiclesetting/security/"
security_view = security + "views/SecurityOtherView;"
security_vm = security + "viewmodels/SecurityViewModel;"
security_model = security + "models/SecurityModel;"
require(security_view, "<init>", "(" + binding + ")V")
require(security_view, "wiperMaintenanceModeView",
        vehicle + "vehiclesetting/common/view/TitleWithSwitchViewForFunction;")
require(security_view, "isExhibitionMode", "()Z")
require(security_vm, "<init>", "()V")
require(security_vm, "securityModel", security_model)
for getter in ("getVehGear", "getWiperWorkStatus", "getExhibitionMode"):
    require(security_vm, getter, "()Lkotlinx/coroutines/flow/StateFlow;")
require(vehicle + "common/arc/BaseViewModel;", "isAccOn", "()Lkotlinx/coroutines/flow/StateFlow;")
stock_security = cls(security_view)
assert all(value in stock_security for value in (
    "vc_alias_wiper_maintenance_mode", ".setTouchIntercept:", ".setOnUnableListener:",
    ".handleSwitchChecked:", ".onViewEnable:", ".setSwitchChecked:",
))
assert ".onIntercept:" in cls(vehicle + "common/view/VehSwitch;")
assert "vc_alias_wiper_maintenance_mode" in cls(security_model)

body = vehicle + "vehiclesetting/carbody/"
lock_binding = vehicle + "common/databinding/FragmentViewholderCarmodelBinding;"
lock_view = body + "views/DoorAndWindowLockSubView;"
lock_vm = body + "viewmodels/CarBodySeatAndWindowViewModel;"
lock_model = body + "models/SeatAndWindowModel;"
require(lock_binding, "inflate", "(Landroid/view/LayoutInflater;)" + lock_binding)
require(lock_view, "<init>", "(" + lock_binding + ")V")
require(lock_view, "mLeavingLockSwitch", vehicle + "vehiclesetting/common/view/TitleWithSwitchViewForFunction;")
require(lock_vm, "<init>", "()V")
require(lock_vm, "model", lock_model)
assert "vc_alias_smart_leaving_lock" in cls(lock_view) and "vc_alias_smart_leaving_lock" in cls(lock_model)
assert ".getSmartLeavingLock:" in cls(lock_view) and ".setSwitchChecked:" in cls(lock_view)
print(f"Native B216 contract passed: {checks} exact signatures and native callback/mapping checks")
