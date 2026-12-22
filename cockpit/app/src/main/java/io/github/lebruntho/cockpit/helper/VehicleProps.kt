package io.github.lebruntho.cockpit.helper

import android.os.IBinder
import io.github.lebruntho.cockpit.drive.CarReading
import io.github.lebruntho.cockpit.drive.ParkLogic
import io.github.lebruntho.cockpit.emu.Emu
import io.github.lebruntho.cockpit.emu.EmuCar
import io.github.lebruntho.cockpit.root.Protocol

/**
 * Lecture seule des propriétés véhicule (VHAL), par réflexion sur le binder « car_service »
 * (ICar → ICarProperty.getProperty). On n'utilise pas Car.createCar : il exige un vrai processus
 * d'appli (bindService), ce que l'assistant lancé par app_process n'est pas.
 * L'assistant étant root, les propriétés constructeur (rapport, vitesse) sont lisibles.
 * Aucune écriture : seule getProperty est appelée.
 */
class VehicleProps {
    private val propertyService: Any by lazy {
        val carBinder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, "car_service") as IBinder? ?: error("car_service introuvable")
        val car = Class.forName("android.car.ICar\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, carBinder)!!
        val propBinder = car.javaClass.getMethod("getCarService", String::class.java)
            .invoke(car, "property") as IBinder? ?: error("service « property » introuvable")
        Class.forName("android.car.hardware.property.ICarProperty\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, propBinder)!!
    }
    private val getProperty by lazy {
        propertyService.javaClass.getMethod("getProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
    }

    /** Vérifie l'accès au service (lève une exception sinon). */
    fun connect() { if (!Emu.ON) getProperty.hashCode() }

    /** Valeur brute de la propriété (zone 0), ou null si indisponible. */
    fun read(propId: Int): Any? {
        if (Emu.ON) return EmuCar.vehicle(propId)   // banc d'essai sur émulateur seulement (outils/emu)
        val v = try {
            getProperty.invoke(propertyService, propId, 0)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        } ?: return null
        val status = v.javaClass.getMethod("getStatus").invoke(v) as Int
        if (status != 0) return null
        return v.javaClass.getMethod("getValue").invoke(v)
    }

    fun readInt(propId: Int): Int? = (read(propId) as? Number)?.toInt()
    fun readFloat(propId: Int): Float? = (read(propId) as? Number)?.toFloat()?.takeIf { it.isFinite() }

    /**
     * Rapport et vitesses en une lecture qui distingue « non publiée » (null) de « lecture en échec » (nom ajouté à
     * [CarReading.failed]). « Non disponible » renvoyé par le service voiture est une réponse, pas un échec
     * ([ParkLogic.unavailableCode]).
     */
    fun readCar(): CarReading {
        val failed = HashSet<String>()
        fun <T> safe(name: String, f: () -> T?): T? = try { f() } catch (e: Throwable) {
            // android.os.ServiceSpecificException est caché dans le SDK public : lu par réflexion.
            val code = if (e.javaClass.name == "android.os.ServiceSpecificException")
                runCatching { e.javaClass.getField("errorCode").getInt(e) }.getOrNull() else null
            if (code == null || !ParkLogic.unavailableCode(code)) failed += name
            null
        }
        val gear = safe(ParkLogic.GEAR) { readInt(Protocol.PROP_GEAR) }
        val speed = safe(ParkLogic.SPEED) { readInt(Protocol.PROP_SPEED) }
        val vspeed = safe(ParkLogic.VSPEED) { readFloat(Protocol.PROP_VEHICLE_SPEED) }
        return CarReading(gear, speed, vspeed, failed)
    }
}
