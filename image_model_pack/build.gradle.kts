plugins {
    id("com.android.asset-pack")
}

assetPack {
    packName = "image_models"
    dynamicDelivery {
        deliveryType = "install-time"
    }
}
