package ru.techfix.mobile.ui.profile;

import android.graphics.Typeface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.navigation.fragment.NavHostFragment;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import ru.techfix.mobile.R;
import ru.techfix.mobile.data.Models;
import ru.techfix.mobile.data.TechFixRepository;
import ru.techfix.mobile.databinding.ViewProfileItemBinding;
import ru.techfix.mobile.databinding.ViewProfileVisitBinding;
import ru.techfix.mobile.databinding.ViewProfileVisitsBinding;
import ru.techfix.mobile.databinding.ViewScheduleDayBinding;

/** Визиты клиента и недельный график мастерской на экране профиля. */
final class ProfileSchedule {
    private static final Locale RUSSIAN = new Locale("ru");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEE, d MMMM", RUSSIAN);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", RUSSIAN);
    private static final LocalTime OPEN = LocalTime.of(9, 0);
    private static final LocalTime CLOSE = LocalTime.of(21, 0);

    private final ProfileFragment fragment;
    private final TechFixRepository repository;
    private final ViewProfileItemBinding header;
    private final ViewProfileVisitsBinding visits;
    private final LinearLayout week;
    private final TextView requestCount;
    private final Runnable tick = this::updateClock;
    private int loadVersion;
    private DayOfWeek markedDay;
    private Instant nextVisit;

    /** Подключает компоненты профиля и восстанавливает раскрытие недельного графика. */
    ProfileSchedule(ProfileFragment fragment, TechFixRepository repository,
            ViewProfileVisitsBinding visits, ViewProfileItemBinding header, TextView requestCount,
            boolean expanded) {
        this.fragment = fragment;
        this.repository = repository;
        this.visits = visits;
        this.header = header;
        this.requestCount = requestCount;
        LinearLayout group = header.getRoot();
        week = (LinearLayout) fragment.getLayoutInflater().inflate(R.layout.view_workshop_week, group, false);
        group.addView(week, group.indexOfChild(header.row) + 1);
        setExpanded(expanded);
        header.row.setOnClickListener(v -> setExpanded(!isExpanded()));
    }

    /** Возвращает состояние недельного графика для сохранения при пересоздании экрана. */
    boolean isExpanded() {
        return week.getVisibility() == View.VISIBLE;
    }

    /** Переключает список дней и сообщает новое состояние службе специальных возможностей. */
    private void setExpanded(boolean expanded) {
        week.setVisibility(expanded ? View.VISIBLE : View.GONE);
        header.chevron.setRotation(expanded ? 270 : 90);
        ViewCompat.setStateDescription(header.row, fragment.getString(
                expanded ? R.string.schedule_expanded : R.string.schedule_collapsed));
    }

    /** Обновляет время мастерской и запрашивает актуальные записи при открытии профиля. */
    void start() {
        updateClock();
        loadVisits();
    }

    /** Отменяет таймер и игнорирует ответы, пришедшие после ухода с экрана. */
    void stop() {
        header.row.removeCallbacks(tick);
        loadVersion++;
        nextVisit = null;
    }

    /** Обновляет состояние мастерской в её часовом поясе, в том числе при смене дня. */
    private void updateClock() {
        ZonedDateTime now = ZonedDateTime.now(Models.WORKSHOP_ZONE);
        LocalTime time = now.toLocalTime();
        boolean open = !time.isBefore(OPEN) && time.isBefore(CLOSE);
        int status = open ? R.string.hours_open
                : time.isBefore(OPEN) ? R.string.hours_before_open : R.string.hours_after_close;
        header.subtitle.setText(fragment.getString(status, TIME.format(open ? CLOSE : OPEN)));
        if (markedDay != now.getDayOfWeek()) drawWeek(now.getDayOfWeek());
        if (nextVisit != null && now.toInstant().isAfter(nextVisit)) loadVisits();
        header.row.postDelayed(tick, 60_000 - now.getSecond() * 1000L - now.getNano() / 1_000_000);
    }

    /** Подписывает все семь дней и выделяет сегодняшний текстом и начертанием. */
    private void drawWeek(DayOfWeek today) {
        markedDay = today;
        week.removeViews(1, week.getChildCount() - 1);
        for (DayOfWeek day : DayOfWeek.values()) {
            ViewScheduleDayBinding row = ViewScheduleDayBinding.inflate(fragment.getLayoutInflater(), week, false);
            String name = day.getDisplayName(TextStyle.FULL_STANDALONE, RUSSIAN);
            name = name.substring(0, 1).toUpperCase(RUSSIAN) + name.substring(1);
            row.day.setText(day == today ? fragment.getString(R.string.hours_today, name) : name);
            row.hours.setText(fragment.getString(R.string.hours_interval, TIME.format(OPEN), TIME.format(CLOSE)));
            if (day == today) row.day.setTypeface(row.day.getTypeface(), Typeface.BOLD);
            week.addView(row.getRoot());
        }
    }

    /** Загружает заявки один раз для расписания и счётчика заказов в профиле. */
    private void loadVisits() {
        int version = ++loadVersion;
        nextVisit = null;
        visits.message.setVisibility(View.VISIBLE);
        visits.message.setText(R.string.api_loading);
        visits.appointments.removeAllViews();
        visits.action.setText(R.string.home_book_repair);
        visits.action.setOnClickListener(v -> NavHostFragment.findNavController(fragment).navigate(R.id.bookingFragment));
        android.app.Activity activity = fragment.requireActivity();
        repository.getRequests().whenComplete((requests, error) -> activity.runOnUiThread(() -> {
            if (version != loadVersion) return;
            if (error != null || requests == null) {
                visits.message.setText(R.string.profile_visits_error);
                visits.action.setText(R.string.profile_visits_retry);
                visits.action.setOnClickListener(v -> loadVisits());
                return;
            }
            if (requestCount != null) requestCount.setText(String.valueOf(requests.size()));
            showVisits(requests);
        }));
    }

    /** Оставляет будущие подтверждённые записи и размещает ближайший визит первым. */
    private void showVisits(List<Models.RepairRequest> requests) {
        Instant now = Instant.now();
        List<Models.RepairRequest> upcoming = new ArrayList<>();
        for (Models.RepairRequest request : requests) {
            if (request.status == Models.RequestStatus.CONFIRMED && request.visitAt != null
                    && !request.visitAt.toInstant().isBefore(now)) upcoming.add(request);
        }
        upcoming.sort(Comparator.comparing(r -> r.visitAt.toInstant()));
        if (!upcoming.isEmpty()) nextVisit = upcoming.get(0).visitAt.toInstant();
        visits.message.setText(R.string.profile_visits_empty);
        visits.message.setVisibility(upcoming.isEmpty() ? View.VISIBLE : View.GONE);
        LayoutInflater inflater = fragment.getLayoutInflater();
        for (Models.RepairRequest request : upcoming) {
            ViewProfileVisitBinding row = ViewProfileVisitBinding.inflate(inflater, visits.appointments, false);
            ZonedDateTime local = request.visitAt.atZoneSameInstant(Models.WORKSHOP_ZONE);
            row.time.setText(fragment.getString(R.string.profile_visit_when, DATE.format(local), TIME.format(local)));
            row.service.setText(request.title);
            row.device.setText(request.deviceModel);
            row.branch.setText(request.branchName);
            row.branch.setVisibility(android.text.TextUtils.isEmpty(request.branchName) ? View.GONE : View.VISIBLE);
            row.getRoot().setOnClickListener(v -> {
                Bundle args = new Bundle();
                args.putString("orderId", request.id);
                NavHostFragment.findNavController(fragment).navigate(R.id.orderDetailsFragment, args);
            });
            visits.appointments.addView(row.getRoot());
        }
    }
}
