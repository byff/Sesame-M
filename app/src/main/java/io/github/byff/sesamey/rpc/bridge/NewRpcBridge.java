package io.github.byff.sesamey.rpc.bridge;

import io.github.byff.sesamey.util.XHelpers;
import io.github.byff.sesamey.entity.RpcEntity;
import io.github.byff.sesamey.hook.ApplicationHook;
import io.github.byff.sesamey.model.normal.base.BaseModel;
import io.github.byff.sesamey.rpc.intervallimit.RpcIntervalLimit;
import io.github.byff.sesamey.util.ClassUtil;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.NotificationUtil;
import io.github.byff.sesamey.util.RandomUtil;
import io.github.byff.sesamey.util.RunGeneration;
import io.github.byff.sesamey.util.TaskCancelledException;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;

/** 新版 RPC 接口与抓包记录，最低支持支付宝 v10.3.96.8100 */
public class NewRpcBridge implements RpcBridge {

    private static final String TAG = NewRpcBridge.class.getSimpleName();

    /** 日志里只保留前后各 200 字符，避免整包 JSON 响应把日志撑爆 */
    private static String brief(String s, int max) {
        if (s == null) return "null";
        if (s.length() <= max * 2) return s;
        return s.substring(0, max) + "...(len=" + s.length() + ")..." + s.substring(s.length() - max);
    }

    /**
     * 广告通道（adexchange）应答不回 success/isSuccess 键是正常流量（填充/未填充都如此），
     * 不能按 RPC 错误逐条打 ERROR——一次广告循环十几条请求会把错误日志刷爆。
     */
    private static boolean isAdFacade(String method) {
        return method != null && method.startsWith("com.alipay.adexchange.");
    }

    private ClassLoader loader;

    private Object newRpcInstance;

    private Method parseObjectMethod;

    private Class<?>[] bridgeCallbackClazzArray;

    private Method newRpcCallMethod;

    @Override
    public RpcVersion getVersion() {
        return RpcVersion.NEW;
    }

    @Override
    public void load() throws Exception {
        loader = ApplicationHook.getClassLoader();
        try {
            Object service = XHelpers.callStaticMethod(XHelpers.findClass("com.alipay.mobile.nebulacore.Nebula", loader), "getService");
            Object extensionManager = XHelpers.callMethod(service, "getExtensionManager");
            Method getExtensionByName = extensionManager.getClass().getDeclaredMethod("createExtensionInstance", Class.class);
            getExtensionByName.setAccessible(true);
            newRpcInstance = getExtensionByName.invoke(null, loader.loadClass("com.alibaba.ariver.commonability.network.rpc.RpcBridgeExtension"));
            if (newRpcInstance == null) {
                Object nodeExtensionMap = XHelpers.callMethod(extensionManager, "getNodeExtensionMap");
                if (nodeExtensionMap != null) {
                    @SuppressWarnings("unchecked")
                    Map<Object, Map<String, Object>> map = (Map<Object, Map<String, Object>>) nodeExtensionMap;
                    for (Map.Entry<Object, Map<String, Object>> entry : map.entrySet()) {
                        Map<String, Object> map1 = entry.getValue();
                        for (Map.Entry<String, Object> entry1 : map1.entrySet()) {
                            if ("com.alibaba.ariver.commonability.network.rpc.RpcBridgeExtension".equals(entry1.getKey())) {
                                newRpcInstance = entry1.getValue();
                                break;
                            }
                        }
                    }
                }
                if (newRpcInstance == null) {
                    Log.i(TAG, "get newRpcInstance null");
                    throw new RuntimeException("get newRpcInstance is null");
                }
            }
            parseObjectMethod = loader.loadClass("com.alibaba.fastjson.JSON").getMethod("parseObject", String.class);
            Class<?> bridgeCallbackClazz = loader.loadClass("com.alibaba.ariver.engine.api.bridge.extension.BridgeCallback");
            bridgeCallbackClazzArray = new Class[]{bridgeCallbackClazz};
            newRpcCallMethod = newRpcInstance.getClass().getMethod("rpc"
                    , String.class
                    , boolean.class
                    , boolean.class
                    , String.class
                    , loader.loadClass(ClassUtil.JSON_OBJECT_NAME)
                    , String.class
                    , loader.loadClass(ClassUtil.JSON_OBJECT_NAME)
                    , boolean.class
                    , boolean.class
                    , int.class
                    , boolean.class
                    , String.class
                    , loader.loadClass("com.alibaba.ariver.app.api.App")
                    , loader.loadClass("com.alibaba.ariver.app.api.Page")
                    , loader.loadClass("com.alibaba.ariver.engine.api.bridge.model.ApiContext")
                    , bridgeCallbackClazz
            );
        } catch (Exception e) {
            Log.i(TAG, "get newRpcCallMethod err:");
            throw e;
        }
    }

    @Override
    public void unload() {
        newRpcCallMethod = null;
        bridgeCallbackClazzArray = null;
        parseObjectMethod = null;
        newRpcInstance = null;
        loader = null;
    }

    public String requestString(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        RpcEntity resRpcEntity = requestObject(rpcEntity, tryCount, retryInterval);
        if (resRpcEntity != null) {
            return resRpcEntity.getResponseString();
        }
        return null;
    }

    /**
     * 把调用方拼好的信封 JSON 原样发给 RpcBridgeExtension.rpc，不做任何字段加工。
     * 用来逐字节复现抓包里的真实请求（例如手点的 platformTaskSignUp 信封只有 4 个字段）。
     */
    @Override
    public String requestRawEnvelope(String method, String envelopeJson) {
        if (ApplicationHook.isOffline()) {
            return null;
        }
        final String[] result = new String[1];
        try {
            RpcIntervalLimit.enterIntervalLimit(method);
            newRpcCallMethod.invoke(newRpcInstance, method, false, false, "json",
                    parseObjectMethod.invoke(null, envelopeJson),
                    "", null, true, false, 0, false, "", null, null, null,
                    Proxy.newProxyInstance(loader, bridgeCallbackClazzArray, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method innerMethod, Object[] args) {
                            if (args != null && args.length == 1 && "sendJSONResponse".equals(innerMethod.getName())) {
                                try {
                                    result[0] = (String) XHelpers.callMethod(args[0], "toJSONString");
                                } catch (Throwable ignored) {
                                }
                            }
                            return null;
                        }
                    })
            );
        } catch (Throwable t) {
            Log.error("raw envelope | method: " + method + " err:");
            Log.printStackTrace(t);
        }
        return result[0];
    }

    @Override
    public RpcEntity requestObject(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        // 本代已作废就不再发请求，避免旧代继续消耗资产
        if (RunGeneration.isStale()) {
            throw new TaskCancelledException();
        }
        if (ApplicationHook.isOffline()) {
            return null;
        }
        int id = rpcEntity.hashCode();
        String method = rpcEntity.getRequestMethod();
        String data = rpcEntity.getRequestData();
        String relation = rpcEntity.getRequestRelation();
        try {
            int count = 0;
            do {
                count++;
                try {
                    RpcIntervalLimit.enterIntervalLimit(method);
                    newRpcCallMethod.invoke(
                            newRpcInstance, method, false, false, "json", parseObjectMethod.invoke(null, "{\"__apiCallStartTime\":" + System.currentTimeMillis() + ",\"apiCallLink\":\"XRiverNotFound\",\"execEngine\":\"XRiver\",\"operationType\":\"" + method + "\",\"requestData\":" + data + (relation == null ? "" : ",\"relationLocal\":" + relation) + "}"), "", null, true, false, 0, false, "", null, null, null, Proxy.newProxyInstance(loader, bridgeCallbackClazzArray, new InvocationHandler() {
                                @Override
                                public Object invoke(Object proxy, Method innerMethod, Object[] args) {
                                    if (args.length == 1 && "sendJSONResponse".equals(innerMethod.getName())) {
                                        try {
                                            Object obj = args[0];
                                            rpcEntity.setResponseObject(obj, (String) XHelpers.callMethod(obj, "toJSONString"));
                                            if (!(Boolean) XHelpers.callMethod(obj, "containsKey", "success")
                                                    && !(Boolean) XHelpers.callMethod(obj, "containsKey", "isSuccess")) {
                                                rpcEntity.setError();
                                                if (!isAdFacade(rpcEntity.getRequestMethod())) {
                                                    Log.error("new rpc response | id: " + rpcEntity.hashCode() + " | method: " + rpcEntity.getRequestMethod()
                                                            + " args: " + brief(rpcEntity.getRequestData(), 200) + " | data: " + brief(rpcEntity.getResponseString(), 200));
                                                }
                                            }
                                        } catch (Exception e) {
                                            rpcEntity.setError();
                                            Log.error("new rpc response | id: " + id + " | method: " + method + " err:");
                                            Log.printStackTrace(e);
                                        }
                                    }
                                    return null;
                                }
                            })
                    );
                    if (!rpcEntity.getHasResult()) {
                        return null;
                    }
                    if (!rpcEntity.getHasError()) {
                        return rpcEntity;
                    }
                    try {
                        String errorCode = (String) XHelpers.callMethod(rpcEntity.getResponseObject(), "getString", "error");
                        if ("2000".equals(errorCode)) {
                            if (!ApplicationHook.isOffline()) {
                                ApplicationHook.setOffline(true);
                                NotificationUtil.updateStatusText("登录超时");
                                if (BaseModel.getTimeoutRestart().getValue()) {
                                    Log.record("尝试重新登录");
                                    ApplicationHook.reLogin();
                                }
                            }
                            return null;
                        }
                        return rpcEntity;
                    } catch (Exception e) {
                        Log.error("new rpc response | id: " + id + " | method: " + method + " get err:");
                        Log.printStackTrace(e);
                    }
                    if (retryInterval < 0) {
                        try {
                            Thread.sleep(600 + RandomUtil.delay());
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    } else if (retryInterval > 0) {
                        try {
                            Thread.sleep(retryInterval);
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    }
                } catch (Throwable t) {
                    Log.error("new rpc request | id: " + id + " | method: " + method + " err:");
                    Log.printStackTrace(t);
                    if (retryInterval < 0) {
                        try {
                            Thread.sleep(600 + RandomUtil.delay());
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    } else if (retryInterval > 0) {
                        try {
                            Thread.sleep(retryInterval);
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            } while (count < tryCount);
            return null;
        } finally {
            Log.debug("New RPC\n方法: " + method + "\n参数: " + data + "\n数据: " + rpcEntity.getResponseString() + "\n");
        }
    }

    public RpcEntity newAsyncRequest(RpcEntity rpcEntity, int tryCount, int retryInterval) {
        if (ApplicationHook.isOffline()) {
            return null;
        }
        int id = rpcEntity.hashCode();
        String method = rpcEntity.getRequestMethod();
        String args = rpcEntity.getRequestData();
        try {
            int count = 0;
            do {
                count++;
                try {
                    synchronized (rpcEntity) {
                        newRpcCallMethod.invoke(
                                newRpcInstance, method, false, false, "json", parseObjectMethod.invoke(null, "{\"__apiCallStartTime\":" + System.currentTimeMillis() + ",\"apiCallLink\":\"XRiverNotFound\",\"execEngine\":\"XRiver\",\"operationType\":\"" + method + "\",\"requestData\":" + args + "}"), "", null, true, false, 0, false, "", null, null, null, Proxy.newProxyInstance(loader, bridgeCallbackClazzArray, new InvocationHandler() {
                                    @Override
                                    public Object invoke(Object proxy, Method innerMethod, Object[] innerArgs) {
                                        if (innerArgs.length == 1 && "sendJSONResponse".equals(innerMethod.getName())) {
                                            try {
                                                synchronized (rpcEntity) {
                                                    Object obj = innerArgs[0];
                                                    String result = (String) XHelpers.callMethod(obj, "toJSONString");
                                                    rpcEntity.setResponseObject(obj, result);
                                                    if (!(Boolean) XHelpers.callMethod(obj, "containsKey", "success")
                                                            && !(Boolean) XHelpers.callMethod(obj, "containsKey", "isSuccess")) {
                                                        rpcEntity.setError();
                                                        if (!isAdFacade(rpcEntity.getRequestMethod())) {
                                                            Log.error("new rpc response | id: " + rpcEntity.hashCode() + " | method: " + rpcEntity.getRequestMethod()
                                                                    + " args: " + brief(rpcEntity.getRequestData(), 200) + " | data: " + brief(rpcEntity.getResponseString(), 200));
                                                        }
                                                    }
                                                    Thread thread = rpcEntity.getRequestThread();
                                                    if (thread != null) {
                                                        rpcEntity.notifyAll();
                                                    }
                                                }
                                            } catch (Exception e) {
                                                rpcEntity.setError();
                                                Log.error("new rpc response | id: " + id + " | method: " + method + " err:");
                                                Log.printStackTrace(e);
                                                synchronized (rpcEntity) {
                                                    Thread thread = rpcEntity.getRequestThread();
                                                    if (thread != null) {
                                                        rpcEntity.notifyAll();
                                                    }
                                                }
                                            }
                                        }
                                        return null;
                                    }
                                })
                        );
                        rpcEntity.wait(30_000);
                    }
                    if (!rpcEntity.getHasResult()) {
                        return null;
                    }
                    if (!rpcEntity.getHasError()) {
                        return rpcEntity;
                    }
                    try {
                        String errorCode = (String) XHelpers.callMethod(rpcEntity.getResponseObject(), "getString", "error");
                        if ("2000".equals(errorCode)) {
                            if (!ApplicationHook.isOffline()) {
                                ApplicationHook.setOffline(true);
                                NotificationUtil.updateStatusText("登录超时");
                                if (BaseModel.getTimeoutRestart().getValue()) {
                                    Log.record("尝试重新登录");
                                    ApplicationHook.reLogin();
                                }
                            }
                            return null;
                        }
                        return rpcEntity;
                    } catch (Exception e) {
                        Log.error("new rpc response | id: " + id + " | method: " + method + " get err:");
                        Log.printStackTrace(e);
                    }
                    if (retryInterval < 0) {
                        try {
                            Thread.sleep(600 + RandomUtil.delay());
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    } else if (retryInterval > 0) {
                        try {
                            Thread.sleep(retryInterval);
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    }
                } catch (Throwable t) {
                    Log.error("new rpc request | id: " + id + " | method: " + method + " err:");
                    Log.printStackTrace(t);
                    if (retryInterval < 0) {
                        try {
                            Thread.sleep(600 + RandomUtil.delay());
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    } else if (retryInterval > 0) {
                        try {
                            Thread.sleep(retryInterval);
                        } catch (InterruptedException e) {
                            Log.printStackTrace(e);
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            } while (count < tryCount);
            return null;
        } finally {
            Log.debug("New RPC\n方法: " + method + "\n参数: " + args + "\n数据: " + rpcEntity.getResponseString() + "\n");
        }
    }

}
