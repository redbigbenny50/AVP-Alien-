package com.alien.common.property;

import com.blib.api.common.property.v1.BLibPropertyKey;
import com.blib.api.common.property.v1.serializer.BLibPropertySerializers;

public class AlienProperties {

    public static class Entities {

        private static final BLibPropertyKey.Parent ENTITIES = BLibPropertyKey.parent("entities");

        public static class Acid {

            private static final BLibPropertyKey.Parent ACID = ENTITIES.child("acid");

            public static final BLibPropertyKey.Leaf<Float> ATTACK_DAMAGE = ACID.leaf("attack_damage", BLibPropertySerializers.FLOAT);

        }
    }

    public static class Hive {

        private static final BLibPropertyKey.Parent HIVE = BLibPropertyKey.parent("hive");

        public static final BLibPropertyKey.Leaf<Boolean> DARKEN_SCREEN = HIVE.leaf("darken_screen", BLibPropertySerializers.BOOLEAN);
    }
}
