package com.example.myapplicationproject

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.utils.GeofenceHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.io.File
import java.util.Locale

class MapPickFragment : Fragment() {

    companion object {
        const val EXTRA_MODE = "extra_mode"
        const val MODE_HOME = "home"
        const val MODE_DESTINATION = "destination"

        // 預設為嘉義大學蘭潭校區座標
        const val DEFAULT_LAT = 23.4697
        const val DEFAULT_LNG = 120.4855

        fun newInstance(mode: String): MapPickFragment {
            return MapPickFragment().apply {
                arguments = bundleOf(EXTRA_MODE to mode)
            }
        }
    }

    private var mode: String = MODE_HOME
    private lateinit var mapView: MapView
    private lateinit var tvCoordinates: TextView
    private lateinit var btnSave: Button

    private var selectedGeoPoint: GeoPoint = GeoPoint(DEFAULT_LAT, DEFAULT_LNG)
    private var marker: Marker? = null
    private var circlePolygon: Polygon? = null
    private var radiusMeters: Float = GeofenceHelper.HOME_RADIUS_M

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = arguments?.getString(EXTRA_MODE) ?: MODE_HOME
        radiusMeters = if (mode == MODE_DESTINATION) {
            GeofenceHelper.DESTINATION_RADIUS_M
        } else {
            GeofenceHelper.HOME_RADIUS_M
        }

        // 配置 osmdroid 快取放至 App 私有快取資料夾，避免外部儲存權限
        Configuration.getInstance().apply {
            // OpenStreetMap 會封鎖 com.example.* 這類範例套件名稱，必須用能辨識本 App 的名稱（不含個人資料）
            userAgentValue = "OnTimeDepartureHelper/1.0 (Android course project; osmdroid)"
            osmdroidBasePath = File(requireContext().cacheDir, "osmdroid")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_map_pick, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        mapView = view.findViewById(R.id.mapView)
        tvCoordinates = view.findViewById(R.id.tvCoordinates)
        btnSave = view.findViewById(R.id.btnSave)

        mapView.setTileSource(TileSourceFactory.MAPNIK)
        mapView.setMultiTouchControls(true)

        btnSave.text = if (mode == MODE_DESTINATION) "設為目的地" else "設為住處"

        initOverlaysAndLocation()

        btnSave.setOnClickListener {
            saveLocation()
        }
    }

    private fun initOverlaysAndLocation() {
        val appContext = requireContext().applicationContext

        viewLifecycleOwner.lifecycleScope.launch {
            val initialGeoPoint = withContext(Dispatchers.IO) {
                if (mode == MODE_DESTINATION) {
                    val trip = DatabaseHelper(appContext).getTrips().firstOrNull()
                    if (trip != null && trip.latitude != 0.0 && trip.longitude != 0.0) {
                        GeoPoint(trip.latitude, trip.longitude)
                    } else {
                        GeoPoint(DEFAULT_LAT, DEFAULT_LNG)
                    }
                } else {
                    val home = GeofenceHelper.getHome(appContext)
                    if (home != null) {
                        GeoPoint(home.first, home.second)
                    } else {
                        GeoPoint(DEFAULT_LAT, DEFAULT_LNG)
                    }
                }
            }

            if (!isAdded) return@launch

            mapView.controller.setZoom(16.0)
            mapView.controller.setCenter(initialGeoPoint)

            // 監聽點擊地圖更換位置
            val mapEventsReceiver = object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                    if (p != null) {
                        updateSelectedLocation(p)
                    }
                    return true
                }

                override fun longPressHelper(p: GeoPoint?): Boolean = false
            }

            mapView.overlays.add(0, MapEventsOverlay(mapEventsReceiver))
            // OpenStreetMap 使用規範：地圖上必須標示「© OpenStreetMap contributors」
            mapView.overlays.add(CopyrightOverlay(requireContext()))

            // 建立標記與圍欄圓圈
            val m = Marker(mapView).apply {
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = if (mode == MODE_DESTINATION) "目的地圍欄" else "住處圍欄"
            }
            marker = m
            mapView.overlays.add(m)

            val poly = Polygon(mapView).apply {
                fillColor = 0x331976D2.toInt()
                strokeColor = 0xAA1976D2.toInt()
                strokeWidth = 2f
            }
            circlePolygon = poly
            mapView.overlays.add(poly)

            updateSelectedLocation(initialGeoPoint)
        }
    }

    private fun updateSelectedLocation(p: GeoPoint) {
        selectedGeoPoint = p
        marker?.position = p

        circlePolygon?.let { poly ->
            val points = Polygon.pointsAsCircle(p, radiusMeters.toDouble())
            poly.points = points
        }

        tvCoordinates.text = String.format(
            Locale.US,
            "目前選擇座標：(%.6f, %.6f)",
            p.latitude,
            p.longitude
        )

        mapView.invalidate()
    }

    private fun saveLocation() {
        val appContext = requireContext().applicationContext
        val lat = selectedGeoPoint.latitude
        val lng = selectedGeoPoint.longitude

        viewLifecycleOwner.lifecycleScope.launch {
            if (mode == MODE_DESTINATION) {
                val updated = withContext(Dispatchers.IO) {
                    val db = DatabaseHelper(appContext)
                    val trip = db.getTrips().firstOrNull() ?: return@withContext false
                    db.updateTripLocation(trip.id, lat, lng)
                    GeofenceHelper.sync(appContext, trip.copy(latitude = lat, longitude = lng))
                    true
                }

                if (!isAdded) return@launch

                if (updated) {
                    Toast.makeText(requireContext(), "已把點選位置設為目的地", Toast.LENGTH_SHORT).show()
                    parentFragmentManager.setFragmentResult("map_pick_saved", bundleOf())
                    finishFragment()
                } else {
                    Toast.makeText(requireContext(), "請先在「今天」分頁設定行程", Toast.LENGTH_SHORT).show()
                }
            } else {
                GeofenceHelper.setHome(appContext, lat, lng)
                withContext(Dispatchers.IO) {
                    try {
                        GeofenceHelper.syncFromDb(appContext)
                    } catch (_: Exception) { }
                }

                if (!isAdded) return@launch

                Toast.makeText(requireContext(), "已把點選位置設為住處", Toast.LENGTH_SHORT).show()
                parentFragmentManager.setFragmentResult("map_pick_saved", bundleOf())
                finishFragment()
            }
        }
    }

    private fun finishFragment() {
        val mainActivity = activity as? MainActivity
        if (mainActivity != null) {
            mainActivity.closeDetailFragment()
        } else {
            parentFragmentManager.popBackStack()
        }
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mapView.onDetach()
    }
}
