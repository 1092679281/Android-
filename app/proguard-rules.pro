# Shizuku loads the UserService by its component class name and reflectively calls this constructor.
-keep,allowoptimization class com.mcarplay.app.shizuku.CarInputServiceImpl {
    public <init>(android.content.Context);
}
