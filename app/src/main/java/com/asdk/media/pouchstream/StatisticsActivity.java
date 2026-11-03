package com.asdk.media.pouchstream;

import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import androidx.activity.EdgeToEdge;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Minimalistic Material 2 Statistics Dashboard & Connected Clients Monitor.
 */
public class StatisticsActivity extends AppCompatActivity {

    private ImageView ivStatusDot;
    private TextView tvServerStatus;
    private TextView tvServerUptime;

    private TextView tvMetricClients;
    private TextView tvMetricClientsSub;
    private TextView tvMetricSpeed;
    private TextView tvMetricData;
    private TextView tvMetricRequests;

    private TextView tvClientsHeader;
    private TextView tvNoClients;
    private LinearLayout layoutClientsContainer;

    private TextView tvBlockedHeader;
    private LinearLayout layoutBlockedContainer;

    private TextView tvNoRequests;
    private LinearLayout layoutRequestsContainer;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            updateDashboard();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeHelper.applyFromPrefs(this);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_statistics);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.stats_root), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setDisplayShowHomeEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        initViews();
    }

    private void initViews() {
        ivStatusDot = findViewById(R.id.ivStatusDot);
        tvServerStatus = findViewById(R.id.tvServerStatus);
        tvServerUptime = findViewById(R.id.tvServerUptime);

        tvMetricClients = findViewById(R.id.tvMetricClients);
        tvMetricClientsSub = findViewById(R.id.tvMetricClientsSub);
        tvMetricSpeed = findViewById(R.id.tvMetricSpeed);
        tvMetricData = findViewById(R.id.tvMetricData);
        tvMetricRequests = findViewById(R.id.tvMetricRequests);

        tvClientsHeader = findViewById(R.id.tvClientsHeader);
        tvNoClients = findViewById(R.id.tvNoClients);
        layoutClientsContainer = findViewById(R.id.layoutClientsContainer);

        tvBlockedHeader = findViewById(R.id.tvBlockedHeader);
        layoutBlockedContainer = findViewById(R.id.layoutBlockedContainer);

        tvNoRequests = findViewById(R.id.tvNoRequests);
        layoutRequestsContainer = findViewById(R.id.layoutRequestsContainer);
    }

    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu) {
        getMenuInflater().inflate(R.menu.menu_stats, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        } else if (item.getItemId() == R.id.action_refresh) {
            updateDashboard();
            Toast.makeText(this, R.string.action_refresh, Toast.LENGTH_SHORT).show();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateDashboard();
        handler.removeCallbacks(refreshRunnable);
        handler.postDelayed(refreshRunnable, 1000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refreshRunnable);
    }

    private void updateDashboard() {
        boolean isRunning = ServerService.isRunning();
        int port = ServerService.getServerPort();

        // 1. Server Status
        if (isRunning) {
            ivStatusDot.setImageResource(R.drawable.ic_widget_dot_running);
            tvServerStatus.setText(getString(R.string.stats_server_status_running) + " (Port " + port + ")");
            long uptime = ServerStatsManager.getUptimeSeconds();
            tvServerUptime.setText(getString(R.string.stats_uptime, formatUptime(uptime)));
        } else {
            ivStatusDot.setImageResource(R.drawable.ic_widget_dot_stopped);
            tvServerStatus.setText(getString(R.string.stats_server_status_stopped));
            tvServerUptime.setText("--");
        }

        // 2. Metrics Cards
        int activeClients = ServerStatsManager.getActiveClientsCount();
        List<ServerStatsManager.ClientInfo> clients = ServerStatsManager.getAllClients();
        tvMetricClients.setText(String.valueOf(activeClients));
        tvMetricClientsSub.setText(getString(R.string.stats_metric_clients_sub, clients.size()));

        tvMetricSpeed.setText(ServerStatsManager.getGlobalTransferRateFormatted());
        tvMetricData.setText(ServerStatsManager.formatBytes(ServerStatsManager.getGlobalTotalBytes()));
        tvMetricRequests.setText(String.valueOf(ServerStatsManager.getGlobalTotalRequests()));

        // 3. Connected Clients
        tvClientsHeader.setText(getString(R.string.stats_section_clients) + " (" + clients.size() + ")");
        layoutClientsContainer.removeAllViews();
        if (clients.isEmpty()) {
            tvNoClients.setVisibility(View.VISIBLE);
        } else {
            tvNoClients.setVisibility(View.GONE);
            LayoutInflater inflater = LayoutInflater.from(this);
            for (ServerStatsManager.ClientInfo client : clients) {
                View card = inflater.inflate(R.layout.item_stat_client, layoutClientsContainer, false);
                ImageView ivDot = card.findViewById(R.id.ivClientDot);
                TextView tvTitle = card.findViewById(R.id.tvClientTitle);
                TextView tvSubtitle = card.findViewById(R.id.tvClientSubtitle);
                TextView tvFile = card.findViewById(R.id.tvClientFile);
                TextView tvMetrics = card.findViewById(R.id.tvClientMetrics);
                MaterialButton btnBlock = card.findViewById(R.id.btnBlockClient);

                boolean isActive = client.isActive();
                ivDot.setImageResource(isActive ? R.drawable.ic_widget_dot_running : R.drawable.ic_widget_dot_stopped);

                tvTitle.setText(client.ip + " • " + client.deviceGuess);

                String hostPart = (!TextUtils.isEmpty(client.hostname) && !client.hostname.equals(client.ip))
                        ? (client.hostname + " • ") : "";
                long agoSec = Math.max(0, (System.currentTimeMillis() - client.lastSeen) / 1000);
                String timePart = agoSec < 3 ? getString(R.string.stats_client_active_now) : getString(R.string.stats_client_active_ago, (int) agoSec);
                tvSubtitle.setText(hostPart + timePart);

                String currentPath = client.currentPath;
                if (!TextUtils.isEmpty(currentPath) && !"/".equals(currentPath)) {
                    tvFile.setVisibility(View.VISIBLE);
                    tvFile.setText(currentPath);
                } else {
                    tvFile.setVisibility(View.GONE);
                }

                tvMetrics.setText(getString(R.string.stats_client_metrics,
                        ServerStatsManager.formatSpeed(client.getTransferRateBytesPerSec()),
                        ServerStatsManager.formatBytes(client.totalBytes.get()),
                        client.totalRequests.get()));

                boolean isBlocked = ServerStatsManager.isIpBlocked(client.ip);
                if (isBlocked) {
                    btnBlock.setText(R.string.stats_btn_unblock);
                    btnBlock.setOnClickListener(v -> {
                        ServerStatsManager.unblockIp(client.ip);
                        Toast.makeText(this, getString(R.string.stats_toast_ip_unblocked, client.ip), Toast.LENGTH_SHORT).show();
                        updateDashboard();
                    });
                } else {
                    btnBlock.setText(R.string.stats_btn_block);
                    btnBlock.setOnClickListener(v -> confirmBlockIp(client.ip));
                }

                layoutClientsContainer.addView(card);
            }
        }

        // 4. Blocked IPs
        Set<String> blocked = ServerStatsManager.getBlockedIps();
        layoutBlockedContainer.removeAllViews();
        if (blocked.isEmpty()) {
            tvBlockedHeader.setVisibility(View.GONE);
            layoutBlockedContainer.setVisibility(View.GONE);
        } else {
            tvBlockedHeader.setVisibility(View.VISIBLE);
            layoutBlockedContainer.setVisibility(View.VISIBLE);
            LayoutInflater inflater = LayoutInflater.from(this);
            for (String ip : blocked) {
                View card = inflater.inflate(R.layout.item_stat_client, layoutBlockedContainer, false);
                ImageView ivDot = card.findViewById(R.id.ivClientDot);
                TextView tvTitle = card.findViewById(R.id.tvClientTitle);
                TextView tvSubtitle = card.findViewById(R.id.tvClientSubtitle);
                TextView tvFile = card.findViewById(R.id.tvClientFile);
                TextView tvMetrics = card.findViewById(R.id.tvClientMetrics);
                MaterialButton btnBlock = card.findViewById(R.id.btnBlockClient);

                ivDot.setImageResource(R.drawable.ic_widget_dot_stopped);
                tvTitle.setText(ip);
                tvSubtitle.setText("Blocked for current session");
                tvFile.setVisibility(View.GONE);
                tvMetrics.setVisibility(View.GONE);

                btnBlock.setText(R.string.stats_btn_unblock);
                btnBlock.setOnClickListener(v -> {
                    ServerStatsManager.unblockIp(ip);
                    Toast.makeText(this, getString(R.string.stats_toast_ip_unblocked, ip), Toast.LENGTH_SHORT).show();
                    updateDashboard();
                });

                layoutBlockedContainer.addView(card);
            }
        }

        // 5. Recent Requests
        List<ServerStatsManager.RequestRecord> requests = ServerStatsManager.getRecentRequests();
        layoutRequestsContainer.removeAllViews();
        if (requests.isEmpty()) {
            tvNoRequests.setVisibility(View.VISIBLE);
        } else {
            tvNoRequests.setVisibility(View.GONE);
            LayoutInflater inflater = LayoutInflater.from(this);
            int count = Math.min(requests.size(), 30); // show last 30 in UI
            for (int i = 0; i < count; i++) {
                ServerStatsManager.RequestRecord req = requests.get(i);
                View item = inflater.inflate(R.layout.item_stat_request, layoutRequestsContainer, false);
                TextView tvMethod = item.findViewById(R.id.tvReqMethod);
                TextView tvStatus = item.findViewById(R.id.tvReqStatus);
                TextView tvPath = item.findViewById(R.id.tvReqPath);
                TextView tvTime = item.findViewById(R.id.tvReqTime);
                TextView tvDetails = item.findViewById(R.id.tvReqDetails);

                tvMethod.setText(req.method);
                tvStatus.setText(String.valueOf(req.statusCode));
                tvStatus.setTextColor(ContextCompat.getColor(this,
                        req.statusCode >= 400 ? R.color.media_danger : R.color.media_accent));
                tvPath.setText(req.path);
                tvTime.setText(timeFormat.format(new Date(req.timestamp)));
                tvDetails.setText(req.ip + " • " + ServerStatsManager.formatBytes(req.bytesSent) + " • " + req.durationMs + "ms");

                layoutRequestsContainer.addView(item);
            }
        }
    }

    private void confirmBlockIp(String ip) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.stats_dialog_block_title)
                .setMessage(getString(R.string.stats_dialog_block_message, ip))
                .setPositiveButton(R.string.stats_btn_block, (d, w) -> {
                    ServerStatsManager.blockIp(ip);
                    Toast.makeText(this, getString(R.string.stats_toast_ip_blocked, ip), Toast.LENGTH_SHORT).show();
                    updateDashboard();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String formatUptime(long seconds) {
        if (seconds < 60) {
            return seconds + "s";
        } else if (seconds < 3600) {
            return String.format(Locale.US, "%dm %ds", seconds / 60, seconds % 60);
        } else {
            long hours = seconds / 3600;
            long mins = (seconds % 3600) / 60;
            return String.format(Locale.US, "%dh %dm", hours, mins);
        }
    }
}
