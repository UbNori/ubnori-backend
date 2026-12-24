package com.ubnori.user;

public enum AcademicStatus {
    ENROLLED("재학"),
    ON_LEAVE("휴학"),
    GRADUATED("졸업");

    private final String label;

    AcademicStatus(String label) {
        this.label = label;
    }

    /** 감사 기록과 메일에 쓰는 이름. */
    public String label() {
        return label;
    }
}
