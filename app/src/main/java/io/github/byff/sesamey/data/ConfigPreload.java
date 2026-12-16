package io.github.byff.sesamey.data;

import io.github.byff.sesamey.entity.AlipayAntMemberAdTaskList;
import io.github.byff.sesamey.entity.AlipayAntMemberTaskList;
import io.github.byff.sesamey.entity.AlipayGoldenBeansMallItem;
import io.github.byff.sesamey.entity.AlipayGoldTicketTaskList;
import io.github.byff.sesamey.entity.AlipayWelfareFundTaskList;
import io.github.byff.sesamey.util.FileUtil;
import io.github.byff.sesamey.util.StringUtil;
import io.github.byff.sesamey.util.idMap.AnimalIdMap;
import io.github.byff.sesamey.util.idMap.AntDodoTaskListMap;
import io.github.byff.sesamey.util.idMap.AntFarmDoFarmTaskListMap;
import io.github.byff.sesamey.util.idMap.AntFarmDrawMachineTaskListMap;
import io.github.byff.sesamey.util.idMap.AntKitchenTaskListMap;
import io.github.byff.sesamey.util.idMap.AntForestHuntTaskListMap;
import io.github.byff.sesamey.util.idMap.AntForestVitalityTaskListMap;
import io.github.byff.sesamey.util.idMap.AntMemberAdTaskListMap;
import io.github.byff.sesamey.util.idMap.AntMemberTaskListMap;
import io.github.byff.sesamey.util.idMap.AntOceanAntiepTaskListMap;
import io.github.byff.sesamey.util.idMap.AntOceanFishBlackListMap;
import io.github.byff.sesamey.util.idMap.AntOrchardTaskListMap;
import io.github.byff.sesamey.util.idMap.AntSportsTaskListMap;
import io.github.byff.sesamey.util.idMap.AntStallTaskListMap;
import io.github.byff.sesamey.util.idMap.BeachIdMap;
import io.github.byff.sesamey.util.idMap.CooperationIdMap;
import io.github.byff.sesamey.util.idMap.FarmOrnamentsIdMap;
import io.github.byff.sesamey.util.idMap.GameCenterMallItemMap;
import io.github.byff.sesamey.util.idMap.GoldenBeansTaskListMap;
import io.github.byff.sesamey.util.idMap.GoldenBeansMallItemMap;
import io.github.byff.sesamey.util.idMap.MarathonIdMap;
import io.github.byff.sesamey.util.idMap.MemberBenefitIdMap;
import io.github.byff.sesamey.util.idMap.MemberCreditSesameTaskListMap;
import io.github.byff.sesamey.util.idMap.MonopolyTaskListMap;
import io.github.byff.sesamey.util.idMap.NewAncientTreeIdMap;
import io.github.byff.sesamey.util.idMap.OrchardChouChouLeTaskListMap;
import io.github.byff.sesamey.util.idMap.PathThemeMapListMap;
import io.github.byff.sesamey.util.idMap.PlantSceneIdMap;
import io.github.byff.sesamey.util.idMap.PromiseSimpleTemplateIdMap;
import io.github.byff.sesamey.util.idMap.ReserveIdMap;
import io.github.byff.sesamey.util.idMap.TreeIdMap;
import io.github.byff.sesamey.util.idMap.UserIdMap;
import io.github.byff.sesamey.util.idMap.VitalityBenefitIdMap;
import io.github.byff.sesamey.util.idMap.GoldTicketTaskListMap;
import io.github.byff.sesamey.util.idMap.WelfareFundTaskListMap;
import io.github.byff.sesamey.util.idMap.ForestHuntIdMap;
import io.github.byff.sesamey.util.idMap.rpcRequestMap;

/**
 * 配置相关的预加载逻辑（原 SettingsActivity / NewSettingsActivity 中的初始化）。
 * miuix Compose 界面复用同一套数据，必须在这里完成 IdMap 加载与 ConfigV2.load，
 * 否则 SELECT_ONE / SELECT 等字段的选项列表为空。
 */
public final class ConfigPreload {

    private ConfigPreload() {
    }

    public static void prepare(String userId) {
        UserIdMap.setCurrentUserId(userId);
        UserIdMap.load(userId);
        CooperationIdMap.load(userId);
        VitalityBenefitIdMap.load(userId);
        GameCenterMallItemMap.load(userId);
        FarmOrnamentsIdMap.load(userId);
        MemberBenefitIdMap.load(userId);
        PromiseSimpleTemplateIdMap.load(userId);
        TreeIdMap.load();
        ReserveIdMap.load();
        AnimalIdMap.load();
        MarathonIdMap.load();
        NewAncientTreeIdMap.load();
        BeachIdMap.load();
        PlantSceneIdMap.load();
        rpcRequestMap.load();
        ForestHuntIdMap.load();
        MemberCreditSesameTaskListMap.load();
        AntForestVitalityTaskListMap.load();
        AntForestHuntTaskListMap.load();
        AntFarmDoFarmTaskListMap.load();
        AntFarmDrawMachineTaskListMap.load();
        AntKitchenTaskListMap.load();
        AntDodoTaskListMap.load();
        AntOceanAntiepTaskListMap.load();
        AntOceanFishBlackListMap.load();
        AntOrchardTaskListMap.load();
        OrchardChouChouLeTaskListMap.load();
        AntStallTaskListMap.load();
        AntSportsTaskListMap.load();
        PathThemeMapListMap.load();
        AntMemberTaskListMap.load();
        AlipayAntMemberTaskList.clear();
        AntMemberAdTaskListMap.load();
        AlipayAntMemberAdTaskList.clear();
        GoldenBeansTaskListMap.load();
        GoldenBeansMallItemMap.load();
        // 候选实体的静态缓存是注入进程写的，App 进程必须清一次才会重建
        AlipayGoldenBeansMallItem.clear();
        WelfareFundTaskListMap.load();
        AlipayWelfareFundTaskList.clear();
        GoldTicketTaskListMap.load();
        AlipayGoldTicketTaskList.clear();
        MonopolyTaskListMap.load();
        ConfigV2.load(userId);
    }

    public static boolean isEmpty(String userId) {
        return StringUtil.isEmpty(userId);
    }

    public static java.io.File getConfigFile(String userId) {
        if (StringUtil.isEmpty(userId)) {
            return FileUtil.getDefaultConfigV2File();
        }
        return FileUtil.getConfigV2File(userId);
    }
}
