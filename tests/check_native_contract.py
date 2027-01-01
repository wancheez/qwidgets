"""Read-only contract check against dexdump -d output from the pinned native APKs.
Usage: python check_native_contract.py climate.dis
"""
from functools import lru_cache
import re
import sys
from pathlib import Path

texts = [Path(p).read_text(errors="replace") for p in sys.argv[1:]]
assert len(texts) == 1
checks = 0


@lru_cache(maxsize=None)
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


climate = "Lcom/wt/airconditioner/"
require(climate + "app/AirApplication;", "onCreate", "()V")
for binding, owner in [("ContainerSeatVentHeatBinding", "SeatVentHeatContainer"), ("PageFrontAirBinding", "FrontAirContainer")]:
    name = climate + "databinding/" + binding + ";"
    require(name, "inflate", "(Landroid/view/LayoutInflater;)" + name)
    require(name, "getRoot", "()" + climate + "window/view/" + owner + ";")
for name in ["btnMainSeatHeat", "btnMainSeatVent", "btnCopilotSeatHeat", "btnCopilotSeatVent"]:
    require(climate + "databinding/ContainerSeatVentHeatBinding;", name, "Lcom/airbnb/lottie/LottieAnimationView;")
for name in ["animMainHeat", "animMainVent", "animCopilotHeat", "animCopilotVent"]:
    require(climate + "databinding/ContainerSeatVentHeatBinding;", name, "Landroidx/appcompat/widget/AppCompatImageView;")
front = climate + "databinding/PageFrontAirBinding;"
custom = climate + "window/view/custom/"
for name in ["lavRecycleMode", "lavRearDefrost", "lavAc", "lavAuto", "lavFrontAirPower"]:
    require(front, name, custom + "ScaleLottieAnimationView;")
for name in ["fivMinusFanSpeed", "fivAddFanSpeed"]:
    require(front, name, custom + "air/FanImageView;")
require(front, "ccbFanSpeedBar", custom + "air/CustomConditionerBar;")
require(front, "wplMainDriverTemp", custom + "air/WheelPickerLow;")
require(climate + "config/CarConfigUtils;", "removeOnCarConfigChangedListener", "(" + climate + "config/CarConfigUtils$OnCarConfigChangedListener;)V")
assert "Superclass        : 'Landroid/widget/FrameLayout;'" in cls(climate + "window/view/panel/BaseView;")
require("Lcom/openos/skin/WTSkinManager;", "h", "Ljava/util/ArrayList;")
require("Lcom/openos/skin/WTSkinManager;", "g", "()Lcom/openos/skin/WTSkinManager;")
for method in ["detachView", "onDestroy"]:
    require(climate + "basemvp/presenter/BasePresenter;", method, "()V")
assert ".switchSeatHeat:" in cls(climate + "window/view/SeatVentHeatContainer;")
assert ".switchSeatVent:" in cls(climate + "window/view/SeatVentHeatContainer;")
front_ui = cls(climate + "window/view/FrontAirContainer;")
for action in ("switchRecycleMode", "switchWindowDefroster", "setAC", "setAuto", "setACPower",
               "increaseFanSpeed", "reduceFanSpeed", "setFanSpeed", "setTemperature"):
    assert f"FrontAirPresenter;.{action}:" in front_ui, action

# The preset worker uses the same PlatformManager methods as the OEM presenters.
manager = climate + "platform/manager/PlatformManager;"
config = climate + "config/CarConfigUtils;"
air = climate + "platform/data/AirConst$"
seat, window, fan, loop = [air + name + ";" for name in ("Seat", "Window", "FanDirection", "RecycleMode")]
for owner in (manager, config):
    require(owner, "getInstance", "()" + owner)
require(config, "isSevenWindMode", "()Z")
require(manager, "isPlatformReady", "()Z")
for owner, constants in [(seat, "MAIN DEPUTY"), (window, "BACK"),
                         (loop, "OUTSIDE_LOOP INNER_LOOP AUTO_LOOP"),
                         (fan, "FACE FLOOR DEFROST FACE_FLOOR FLOOR_DEFROST FACE_DEFROST "
                               "FACE_FLOOR_DEFROST FACE_SV FLOOR_SV DEFROST_SV")]:
    for constant in constants.split():
        require(owner, constant, owner)
for name in ("isACPowerOn", "isAuto", "isACOpen"):
    require(manager, name, "()Ljava/lang/Boolean;")
for name in ("setACPower", "setAuto", "setAC"):
    require(manager, name, "(Z)V")
for name, arg, result, value in [
        ("FanDirection", "", fan, fan), ("RecycleMode", "", loop, loop),
        ("Temperature", seat, "Ljava/lang/Float;", "F"), ("FanSpeed", "", "Ljava/lang/Integer;", "I"),
        ("SeatHeatLevel", seat, "Ljava/lang/Integer;", "I"), ("SeatVentLevel", seat, "Ljava/lang/Integer;", "I")]:
    require(manager, "get" + name, "(" + arg + ")" + result)
    require(manager, "set" + name, "(" + arg + value + ")V")
require(manager, "isWindowDefrosterOpen", "(" + window + ")Ljava/lang/Boolean;")
require(manager, "setWindowDefroster", "(" + window + "I)V")
presenter = cls(climate + "basemvp/presenter/FrontAirPresenter;")
auto = presenter.split("FrontAirPresenter.switchAuto:()V", 1)[1].split("catches", 1)[0]
assert ".getFanSpeed:" in auto and ".setFanSpeed:" in auto and ".setAuto:" in auto
rear = presenter.split("FrontAirPresenter.switchWindowDefroster:", 1)[1].split("catches", 1)[0]
assert "#int 3 " in rear and ".setWindowDefroster:" in rear
print(f"Climate contract passed: {checks} signatures, base class and native callbacks")
