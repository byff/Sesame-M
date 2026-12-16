package io.github.byff.sesamey.model.base;

import java.util.ArrayList;
import java.util.List;

import io.github.byff.sesamey.data.Model;
import io.github.byff.sesamey.model.extensions.ExtensionsHandle;
import io.github.byff.sesamey.model.normal.answerAI.AnswerAI;
import io.github.byff.sesamey.model.normal.base.BaseModel;
import io.github.byff.sesamey.model.task.ancientTree.AncientTree;
import io.github.byff.sesamey.model.task.antDodo.AntDodo;
import io.github.byff.sesamey.model.task.antFarm.AntFarm;
import io.github.byff.sesamey.model.task.antForest.AntForestV2;
import io.github.byff.sesamey.model.task.antMember.AntMember;
import io.github.byff.sesamey.model.task.antOcean.AntOcean;
import io.github.byff.sesamey.model.task.antOrchard.AntOrchard;
import io.github.byff.sesamey.model.task.antSports.AntSports;
import io.github.byff.sesamey.model.task.antStall.AntStall;
import io.github.byff.sesamey.model.task.friend.FriendModel;
import io.github.byff.sesamey.model.task.greenFinance.GreenFinance;
import io.github.byff.sesamey.model.task.goldenbeans.goldenbeans;
import io.github.byff.sesamey.model.task.protectEcology.ProtectEcology;
import io.github.byff.sesamey.model.task.videoRewards.VideoRewards;
import lombok.Getter;

public class ModelOrder {

    @Getter
    private static final List<Class<? extends Model>> clazzList = new ArrayList<>();

    static {
        clazzList.add(BaseModel.class);
        clazzList.add(AntForestV2.class);
        clazzList.add(AntFarm.class);
        clazzList.add(AntStall.class);
        clazzList.add(AntOrchard.class);
        clazzList.add(ProtectEcology.class);
        clazzList.add(AncientTree.class);
        clazzList.add(AntDodo.class);
        clazzList.add(AntOcean.class);
        clazzList.add(AntSports.class);
        clazzList.add(AntMember.class);
        clazzList.add(GreenFinance.class);
        clazzList.add(goldenbeans.class);
        clazzList.add(AnswerAI.class);
        clazzList.add(FriendModel.class);
        clazzList.add(VideoRewards.class);

        ExtensionsHandle.handleAlphaRequest("ModelOrder", "addExtensionsClass", clazzList);
    }
}