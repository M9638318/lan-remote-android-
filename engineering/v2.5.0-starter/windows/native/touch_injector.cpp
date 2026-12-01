#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <vector>
#include <cstdint>

struct LT_TouchContact {
    UINT32 id;
    INT32 x;
    INT32 y;
    UINT32 phase;       // 0=DOWN, 1=MOVE/UPDATE, 2=UP
    UINT32 pressure;    // 0..1024
    UINT32 orientation; // 0..359
    BOOL primary;
};

static DWORD g_last_error = ERROR_SUCCESS;
static bool g_initialized = false;

extern "C" __declspec(dllexport) BOOL __stdcall LT_Initialize(UINT32 max_contacts) {
    if (max_contacts == 0 || max_contacts > MAX_TOUCH_COUNT) {
        g_last_error = ERROR_INVALID_PARAMETER;
        SetLastError(g_last_error);
        return FALSE;
    }
    if (g_initialized) return TRUE;
    if (!InitializeTouchInjection(max_contacts, TOUCH_FEEDBACK_DEFAULT)) {
        g_last_error = GetLastError();
        return FALSE;
    }
    g_initialized = true;
    g_last_error = ERROR_SUCCESS;
    return TRUE;
}

extern "C" __declspec(dllexport) BOOL __stdcall LT_Inject(const LT_TouchContact* contacts, UINT32 count) {
    if (!g_initialized || contacts == nullptr || count == 0 || count > MAX_TOUCH_COUNT) {
        g_last_error = ERROR_INVALID_PARAMETER;
        SetLastError(g_last_error);
        return FALSE;
    }

    std::vector<POINTER_TOUCH_INFO> frame(count);
    for (UINT32 i = 0; i < count; ++i) {
        const LT_TouchContact& source = contacts[i];
        POINTER_TOUCH_INFO& target = frame[i];
        ZeroMemory(&target, sizeof(target));
        target.pointerInfo.pointerType = PT_TOUCH;
        target.pointerInfo.pointerId = source.id;
        target.pointerInfo.ptPixelLocation.x = source.x;
        target.pointerInfo.ptPixelLocation.y = source.y;
        target.pointerInfo.ptPixelLocationRaw = target.pointerInfo.ptPixelLocation;
        target.pointerInfo.ptHimetricLocation = {0, 0};
        target.pointerInfo.ptHimetricLocationRaw = {0, 0};
        target.pointerInfo.pointerFlags = source.phase == 0
            ? (POINTER_FLAG_DOWN | POINTER_FLAG_INRANGE | POINTER_FLAG_INCONTACT)
            : source.phase == 2
                ? POINTER_FLAG_UP
                : (POINTER_FLAG_UPDATE | POINTER_FLAG_INRANGE | POINTER_FLAG_INCONTACT);
        if (source.primary) target.pointerInfo.pointerFlags |= POINTER_FLAG_PRIMARY;
        target.touchFlags = static_cast<TOUCH_FLAGS>(0);
        target.touchMask = TOUCH_MASK_CONTACTAREA | TOUCH_MASK_PRESSURE | TOUCH_MASK_ORIENTATION;
        target.rcContact = {source.x - 3, source.y - 3, source.x + 3, source.y + 3};
        target.rcContactRaw = target.rcContact;
        target.orientation = source.orientation % 360;
        target.pressure = source.pressure > 1024 ? 1024 : source.pressure;
    }

    if (!InjectTouchInput(count, frame.data())) {
        g_last_error = GetLastError();
        return FALSE;
    }
    g_last_error = ERROR_SUCCESS;
    return TRUE;
}

extern "C" __declspec(dllexport) DWORD __stdcall LT_LastError() {
    return g_last_error;
}

extern "C" __declspec(dllexport) void __stdcall LT_Shutdown() {
    // Windows has no matching shutdown API for InitializeTouchInjection.
    // Keep the process-level injection context initialized until process exit.
}
