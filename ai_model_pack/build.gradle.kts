plugins {
    id("com.android.asset-pack")
}

assetPack {
    packName = "ai_models"
    dynamicDelivery {
        deliveryType = "fast-follow"
    }
}
