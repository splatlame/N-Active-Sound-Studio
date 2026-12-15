package com.grandeur5w.activesound;

/** Translates at the display boundary so sound selections and saved settings use the same IDs. */
final class EnglishUi {
    private EnglishUi() { }

    static String text(String value) {
        if (!StudioLanguage.ENGLISH || value == null || value.isEmpty()) return value;
        switch (value) {
            case "드라이브": return "Drive";
            case "엔진 · 배기": return "Engine & exhaust";
            case "이벤트 사운드": return "Event sounds";
            case "회전 · 전기 사운드": return "Whine & electric sounds";
            case "목록을 불러오지 못했어요. ": return "Couldn’t load the list. ";
            case "차량을 선택하세요": return "Select a vehicle";
            case "설정을 적용하지 못했어요. ": return "Couldn’t apply your settings. ";
            case "홈": return "Home";
            case "음원 저장소": return "Sound storage";
            case "차량 선택": return "Select vehicle";
            case "자유 조합": return "Custom mix";
            case " 페이지": return " page";
            case "차량 사진 · 차량 선택": return "Vehicle photo. Select a vehicle.";
            case "제원 미확인": return "Specifications unavailable";
            case "사운드 프로필": return "Sound profile";
            case "사운드 구성": return "Sound configuration";
            case "기본": return "Default";
            case "사운드 타입 01": return "Sound Type 01";
            case "사운드 타입 02": return "Sound Type 02";
            case "커스텀 ": return "Custom ";
            case "REV 모드": return "REV mode";
            case "사운드 켜기": return "Turn sound on";
            case "사운드 끄기": return "Turn sound off";
            case "REV · 가속 60% · 자동 변속 · 길게 누르기": return "Hold REV for 60% throttle and automatic shifts";
            case "REV Brake · 가상 감속 · 길게 누르기": return "Hold REV Brake to slow down";
            case "실내음": return "Interior";
            case "실외음": return "Exterior";
            case "실내음 / 실외음 전환": return "Switch between interior and exterior sound";
            case "재생 준비": return "Ready to play";
            case "전체 음량": return "Master volume";
            case "해제": return "Unmute";
            case "음소거": return "Mute";
            case "차속 · km/h": return "SPEED · km/h";
            case "브레이크 · bar": return "BRAKE · bar";
            case "단수 변화": return "GEAR CHANGE";
            case "ENGINE / 엔진음": return "Engine sound";
            case "EXHAUST / 배기음": return "Exhaust sound";
            case "채널 사용": return "Enable channel";
            case "연결 음원 미지원": return "No sound assigned";
            case "음원 선택": return "Sound selection";
            case "채널 음량": return "Channel volume";
            case "▶  미리 듣기": return "▶  Preview";
            case "이 차종에 연결된 음원이 없습니다.": return "No sounds are available for this vehicle.";
            case "초기화": return "Reset";
            case "효과 초기화": return "Reset effect";
            case "사용": return "Enable";
            case "음원을 선택하세요": return "Select a sound";
            case "미지원": return "Unavailable";
            case "보조 모터 · 감속음": return "Motor & deceleration";
            case "후진 효과음": return "Reverse sound";
            case "음량": return "Volume";
            case "회전음 강도": return "Whine intensity";
            case "강도": return "Intensity";
            case "RPM·페달 기반 부스트 연출": return "Boost follows engine speed and throttle.";
            case "엔진 RPM 기반 회전수 연출": return "Pitch follows engine speed.";
            case "평균 발생 밀도": return "Average rate";
            case "회/초": return "per sec";
            case "최대 버스트 길이": return "Maximum burst length";
            case "초": return "s";
            case "음원 재생 길이": return "Clip length";
            case "▶  후진음 듣기": return "▶  Preview reverse sound";
            case "▶  선택 음원 듣기": return "▶  Preview selection";
            case "▶  모터음 듣기": return "▶  Preview motor";
            case "현재 프로필 초기화": return "Reset profile";
            case "프로필 초기화": return "Reset profile";
            case "이 차종의 선택한 프로필만 Stock 설정으로 돌아갑니다.": return "Restore this vehicle’s selected profile to its stock settings?";
            case "‹  뒤로": return "‹  Back";
            case "브랜드 검색": return "Search brands";
            case "차량 검색": return "Search vehicles";
            case "이미지 준비 중": return "Image unavailable";
            case "엔진 · 과급기 · 배기량 미확인": return "Engine, induction and displacement unavailable";
            case ", 선택": return ", select";
            case "음원 연결하기": return "Connect sound pack";
            case "액티브 사운드 끄기": return "Turn active sound off";
            case "액티브 사운드 켜기": return "Turn active sound on";
            case "음원 저장소 연결 안내": return "Set up sound storage";
            case "REV · 가상 입력 · ": return "REV · simulated input · ";
            case "차량 신호 · ": return "Vehicle input · ";
            case "가상 입력 · ": return "Simulated input · ";
            case "재생 중": return "Playing";
            case "꺼짐": return "Off";
            case "미수신": return "No signal";
            case "음원 확인 중": return "Checking sounds";
            case "음원 위치": return "Sound pack location";
            case "앱 설치 공간에 복사하지 않고 선택한 위치에서 음원을 읽습니다. 저장소를 바꾸면 재생이 멈추며, 확인 후 직접 켜주세요.": return "Sounds play from the selected location. Changing it stops playback. Turn sound back on after the check finishes.";
            case "차량 연결 프로필 확인됨": return "Vehicle profile recognized";
            case "차량 연결 프로필 준비 중": return "Vehicle profile pending";
            case "차량 호환 정보": return "Vehicle compatibility";
            case "차량 호환 정보 저장": return "Save compatibility report";
            case "음원 다시 확인": return "Recheck sounds";
            case "닫기": return "Close";
            case "음원팩을 연결해 주세요": return "Connect a sound pack";
            case "저장소 확인 중": return "Checking storage";
            case "음원 저장소: ": return "Sound storage: ";
            case "음원이 없어도 차량 선택과 사운드 설정은 사용할 수 있습니다.": return "You can select vehicles and edit settings before connecting a sound pack.";
            case "확인 중  ": return "Checking  ";
            case "음원 확인 중…": return "Checking sounds…";
            case " · 확인 필요": return " · Check required";
            case "프리셋 저장": return "Save preset";
            case "취소": return "Cancel";
            case "사운드 준비 중": return "Preparing sound";
            case "선택한 음원과 설정을 불러오고 있습니다.": return "Loading the selected sounds and settings.";
            case "확인": return "OK";
            case "프리셋 저장 완료": return "Preset saved";
            case "설정 확인": return "Check settings";
            case "선택 안 함 · 음원 선택": return "Select a sound";
            case "저장된 음원 미확인": return "Saved sound unavailable";
            case "연결된 음원 없음": return "No sound assigned";
            case "안내": return "Notice";
            case "터보 회전음": return "Turbo whine";
            case "블로오프음": return "Blow-off valve";
            case "백파이어음": return "Backfire";
            case "팝앤뱅·감속 버블링":
            case "팝앤뱅 · 버블링": return "Pops & burbles";
            case "안티랙":
            case "안티랙 효과음": return "Anti-lag";
            case "변속음 · 크랙": return "Shift crack";
            case "변속기 와인음": return "Transmission whine";
            case "슈퍼차저 회전음": return "Supercharger whine";
            case "리미터":
            case "리미터 효과음": return "Rev limiter";
            case "전기차 모터·감속·후진":
            case "전기차 모터 · 후진음": return "EV motor & reverse";
            case "백파이어 소재 공유 · 발생 조건별 가상 연출": return "Uses backfire samples with separate triggers.";
            case "RPM · 페달 · 기어에 따라 반응합니다.": return "Responds to engine speed, throttle and gear.";
            case "N 액티브 사운드 스튜디오": return "N Active Sound Studio";
            case "자동 시작": return "Auto-start";
            case "시동 시 자동 재생 · 앱에서 ON/OFF": return "Auto-start enabled. Use the app to turn sound on or off.";
            case "시동 음원 준비 · 사운드는 앱에서 ON/OFF": return "Preparing sound at startup. Use the app to turn sound on or off.";
            case "시동 음원 준비 중 · 자동 시작 예정": return "Preparing sound for auto-start";
            case "차량 신호 대기 · 자동 시작 예정": return "Waiting for vehicle signal · auto-start pending";
            case "Active Sound · 음원팩 검사": return "Active Sound · Checking sound pack";
            case "앱 권한으로 저장소와 원본 파일 확인 중": return "Checking storage access and sound files";
            default: return EnglishCatalog.text(value);
        }
    }

    static String effectReset(String name, boolean confirmation) {
        if (StudioLanguage.ENGLISH) return confirmation
                ? "Restore " + text(name) + " to its default settings?" : "Reset " + text(name);
        return name + (confirmation ? "만 기본 설정으로 되돌릴까요?" : "만 초기화");
    }

    static String count(int count, boolean brands) {
        if (StudioLanguage.ENGLISH && count == 1) return brands ? "1 BRAND" : "1 VEHICLE";
        return count + (brands ? " BRANDS" : " VEHICLES");
    }

    static String number(int option) {
        return StudioLanguage.ENGLISH ? "#" + option : option + "번";
    }
}
