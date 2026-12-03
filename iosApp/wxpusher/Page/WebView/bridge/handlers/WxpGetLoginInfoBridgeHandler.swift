import Foundation
import shared

final class WxpGetLoginInfoBridgeHandler: WxpBridgeActionHandler {
    func handle(request: WxpBridgeRequest, context: WxpBridgeContext, emitter: WxpBridgeEmitter) {
        if request.action == "refreshLoginInfo" {
            WxpAppDataService.shared.refreshLoginInfo { info, _ in
                guard info != nil else {
                    emitter.sendBridgeCallback(callbackId: request.callbackId, response: .fail("刷新登录资料失败，请重试"))
                    return
                }
                emitter.sendBridgeCallback(callbackId: request.callbackId, response: .ok())
            }
            return
        }
        guard let loginInfo = WxpAppDataService.shared.getLoginInfo() else {
            emitter.sendBridgeCallback(callbackId: request.callbackId, response: .ok([:]))
            return
        }
        emitter.sendBridgeCallback(
            callbackId: request.callbackId,
            response: .ok(buildDictionary(from: loginInfo))
        )
    }
}
