VERSION 5.00
Object = "{5E9E78A0-531B-11CF-91F6-C2863C385E30}#1.0#0"; "MSFLXGRD.OCX"
Begin VB.Form frmSeleccionaLote
   BorderStyle     =   3  'Fixed Dialog
   Caption         =   "Seleccionar Lote"
   ClientHeight    =   4300
   ClientLeft      =   45
   ClientTop       =   330
   ClientWidth     =   7800
   KeyPreview      =   -1  'True
   MaxButton       =   0   'False
   MinButton       =   0   'False
   ScaleHeight     =   4300
   ScaleWidth      =   7800
   ShowInTaskbar   =   0   'False
   StartUpPosition =   1  'CenterOwner
   Begin MSFlexGridLib.MSFlexGrid grdLotes
      Height          =   2800
      Left            =   120
      TabIndex        =   0
      Top             =   720
      Width           =   7560
      _ExtentX        =   13335
      _ExtentY        =   4939
      _Version        =   393216
      Rows            =   2
      Cols            =   4
      FixedCols       =   0
      AllowBigSelection=   0   'False
      FocusRect       =   0
      HighLight       =   1
      SelectionMode   =   1
   End
   Begin VB.CommandButton cmdAceptar
      Caption         =   "&Aceptar"
      Default         =   -1  'True
      Height          =   495
      Left            =   4920
      TabIndex        =   1
      Top             =   3660
      Width           =   1335
   End
   Begin VB.CommandButton cmdCancelar
      Cancel          =   -1  'True
      Caption         =   "&Cancelar"
      Height          =   495
      Left            =   6345
      TabIndex        =   2
      Top             =   3660
      Width           =   1335
   End
   Begin VB.Label lblProducto
      Caption         =   "Producto"
      Height          =   255
      Left            =   120
      TabIndex        =   3
      Top             =   120
      Width           =   7560
   End
   Begin VB.Label lblAyuda
      Caption         =   "Seleccione el lote fisico a despachar (ordenado por vencimiento). Enter = Aceptar, Esc = Cancelar"
      Height          =   255
      Left            =   120
      TabIndex        =   4
      Top             =   420
      Width           =   7560
   End
End
Attribute VB_Name = "frmSeleccionaLote"
Attribute VB_GlobalNameSpace = False
Attribute VB_Creatable = False
Attribute VB_PredeclaredId = True
Attribute VB_Exposed = False
Option Explicit

' =============================================================================
' SELECTOR DE LOTE (Opcion A - FEFO)
' Saldo por lote = Ingresos del lote (VGRILLAFECV3702)
'                - Egresos con ese lote (VGRILLAFECV35)
'                - Egresos antiguos SIN lote, absorbidos por orden de vencimiento
' Uso:
'   If frmSeleccionaLote.SeleccionarLote(codt, descp, cant) Then
'       lote = frmSeleccionaLote.LoteElegido
'       fven = frmSeleccionaLote.FecVencElegida   ' formato yyyymmdd o ""
'   End If
'   Unload frmSeleccionaLote
' =============================================================================

Private CN As ADODB.Connection
Private mLotes() As String
Private mFVen() As String      ' yyyymmdd o ""
Private mSaldo() As Double
Private mN As Long
Private mCant As Double
Private mOk As Boolean

Public LoteElegido As String
Public FecVencElegida As String

Public Function SeleccionarLote(ByVal pCodt As String, ByVal pDescp As String, ByVal pCant As Double) As Boolean
    Dim i As Long, nConSaldo As Long, idx As Long

    LoteElegido = ""
    FecVencElegida = ""
    mOk = False
    mCant = pCant

    On Error GoTo ErrSel
    CargarLotes Trim$(pCodt), CStr(Year(Date))

    For i = 1 To mN
        If mSaldo(i) > 0 Then
            nConSaldo = nConSaldo + 1
            idx = i
        End If
    Next i

    ' Sin lotes registrados (o sin saldo por lote): venta normal sin lote
    If nConSaldo = 0 Then
        SeleccionarLote = True
        Exit Function
    End If

    ' Un unico lote que cubre la cantidad: se asigna sin abrir ventana
    If nConSaldo = 1 Then
        If mSaldo(idx) >= pCant And Not EstaVencido(idx) Then
            LoteElegido = mLotes(idx)
            FecVencElegida = mFVen(idx)
            SeleccionarLote = True
            Exit Function
        End If
    End If

    ' 2 o mas lotes (o lote unico insuficiente/vencido): el operador elige
    lblProducto.Caption = Trim$(pCodt) & " - " & pDescp & "     |     Cantidad a vender: " & pCant
    LlenarGrilla
    Me.Show vbModal
    SeleccionarLote = mOk
    Exit Function

ErrSel:
    MsgBox "No se pudieron leer los lotes: " & Err.Description & vbCrLf & _
           "La venta continuara sin lote.", vbExclamation, "Lotes"
    LoteElegido = ""
    FecVencElegida = ""
    SeleccionarLote = True
End Function

Private Function Nz(ByVal v As Variant) As Double
    If IsNull(v) Then
        Nz = 0
    ElseIf IsNumeric(v) Then
        Nz = CDbl(v)
    Else
        Nz = 0
    End If
End Function

Private Function FechaDe(ByVal yyyymmdd As String) As Date
    FechaDe = DateSerial(CInt(Left$(yyyymmdd, 4)), CInt(Mid$(yyyymmdd, 5, 2)), CInt(Right$(yyyymmdd, 2)))
End Function

Private Function EstaVencido(ByVal idx As Long) As Boolean
    If Len(mFVen(idx)) = 8 Then
        EstaVencido = (FechaDe(mFVen(idx)) < Date)
    Else
        EstaVencido = False
    End If
End Function

Private Sub CargarLotes(ByVal codt As String, ByVal anio As String)
    Dim rs As New ADODB.Recordset
    Dim colAnio As String
    Dim sinLote As Double, asig As Double, tomar As Double
    Dim i As Long, lt As String, encontrado As Boolean
    Dim vconecta As Prjconecta.Clsconecta

    colAnio = "A" & Chr$(209) & "O"     ' columna ANIO con enie (archivo en ASCII)

    If CN Is Nothing Then
        Set vconecta = New Prjconecta.Clsconecta
        Set CN = vconecta.conecta()
        Set vconecta = Nothing
    End If

    mN = 0
    ReDim mLotes(0)
    ReDim mFVen(0)
    ReDim mSaldo(0)

    ' 1. Ingresos agrupados por lote (02, 37, 08, 07)
    rs.Open "SELECT LTRIM(RTRIM(lote)) AS LOTE, MIN(FEC_VENC) AS FVEN, SUM(CANT) AS CANT " & _
            "FROM VGRILLAFECV3702 WITH (NOLOCK) " & _
            "WHERE CODT = '" & codt & "' AND " & colAnio & " = '" & anio & "' " & _
            "AND ISNULL(LTRIM(RTRIM(lote)), '') <> '' " & _
            "GROUP BY LTRIM(RTRIM(lote)) " & _
            "ORDER BY CASE WHEN MIN(FEC_VENC) IS NULL THEN 1 ELSE 0 END, MIN(FEC_VENC)", _
            CN, adOpenStatic, adLockReadOnly
    Do While Not rs.EOF
        mN = mN + 1
        ReDim Preserve mLotes(mN)
        ReDim Preserve mFVen(mN)
        ReDim Preserve mSaldo(mN)
        mLotes(mN) = rs!LOTE & ""
        If IsDate(rs!FVEN) Then
            mFVen(mN) = Format$(rs!FVEN, "yyyymmdd")
        Else
            mFVen(mN) = ""
        End If
        mSaldo(mN) = Nz(rs!CANT)
        rs.MoveNext
    Loop
    rs.Close
    If mN = 0 Then
        Set rs = Nothing
        Exit Sub
    End If

    ' 2. Egresos (35, 41, 09): con lote -> a su lote; sin lote -> bolsa comun
    rs.Open "SELECT ISNULL(LTRIM(RTRIM(LOTE)), '') AS LOTE, SUM(CANT1) AS CANT " & _
            "FROM VGRILLAFECV35 WITH (NOLOCK) " & _
            "WHERE CODT = '" & codt & "' AND " & colAnio & " = '" & anio & "' " & _
            "AND ISNULL(FLC, '') <> '2' " & _
            "GROUP BY ISNULL(LTRIM(RTRIM(LOTE)), '')", _
            CN, adOpenStatic, adLockReadOnly
    Do While Not rs.EOF
        lt = rs!LOTE & ""
        asig = Nz(rs!CANT)
        If lt = "" Then
            sinLote = sinLote + asig
        Else
            encontrado = False
            For i = 1 To mN
                If UCase$(mLotes(i)) = UCase$(lt) Then
                    mSaldo(i) = mSaldo(i) - asig
                    encontrado = True
                    Exit For
                End If
            Next i
            If Not encontrado Then sinLote = sinLote + asig
        End If
        rs.MoveNext
    Loop
    rs.Close
    Set rs = Nothing

    ' 3. Absorber egresos antiguos sin lote por orden de vencimiento (FEFO)
    For i = 1 To mN
        If mSaldo(i) < 0 Then mSaldo(i) = 0
    Next i
    For i = 1 To mN
        If sinLote <= 0 Then Exit For
        If mSaldo(i) > 0 Then
            If mSaldo(i) < sinLote Then tomar = mSaldo(i) Else tomar = sinLote
            mSaldo(i) = mSaldo(i) - tomar
            sinLote = sinLote - tomar
        End If
    Next i
End Sub

Private Sub LlenarGrilla()
    Dim i As Long, r As Long, estado As String
    With grdLotes
        .Clear
        .Cols = 4
        .Rows = 1
        .FixedRows = 1
        .FormatString = "Lote                                  |Vencimiento        |Saldo        |Estado                    "
        For i = 1 To mN
            If mSaldo(i) > 0 Then
                If EstaVencido(i) Then
                    estado = "VENCIDO"
                ElseIf mSaldo(i) < mCant Then
                    estado = "Saldo insuficiente"
                Else
                    estado = "OK"
                End If
                .AddItem mLotes(i) & vbTab & _
                         IIf(Len(mFVen(i)) = 8, Format$(FechaDe(mFVen(i)), "dd/mm/yyyy"), "") & vbTab & _
                         mSaldo(i) & vbTab & estado
                r = .Rows - 1
                .RowData(r) = i
            End If
        Next i
        If .Rows > 1 Then
            .Row = 1
            .Col = 0
            .ColSel = .Cols - 1
        End If
    End With
End Sub

Private Sub cmdAceptar_Click()
    Dim r As Long, idx As Long
    r = grdLotes.Row
    If r < 1 Or grdLotes.Rows <= 1 Then Exit Sub
    idx = grdLotes.RowData(r)
    If idx < 1 Or idx > mN Then Exit Sub

    If EstaVencido(idx) Then
        MsgBox "El lote " & mLotes(idx) & " esta VENCIDO. No se puede despachar.", vbCritical, "Lotes"
        Exit Sub
    End If

    If mSaldo(idx) < mCant Then
        If MsgBox("El lote " & mLotes(idx) & " solo tiene " & mSaldo(idx) & " unidades y se venderan " & mCant & "." & vbCrLf & _
                  "Desea continuar con este lote?", vbYesNo + vbQuestion, "Lotes") = vbNo Then
            Exit Sub
        End If
    End If

    LoteElegido = mLotes(idx)
    FecVencElegida = mFVen(idx)
    mOk = True
    Me.Hide
End Sub

Private Sub cmdCancelar_Click()
    mOk = False
    Me.Hide
End Sub

Private Sub grdLotes_DblClick()
    cmdAceptar_Click
End Sub

Private Sub Form_QueryUnload(Cancel As Integer, UnloadMode As Integer)
    If UnloadMode = vbFormControlMenu Then
        Cancel = True
        mOk = False
        Me.Hide
    End If
End Sub

Private Sub Form_Unload(Cancel As Integer)
    On Error Resume Next
    If Not CN Is Nothing Then
        If CN.State = adStateOpen Then CN.Close
        Set CN = Nothing
    End If
End Sub
